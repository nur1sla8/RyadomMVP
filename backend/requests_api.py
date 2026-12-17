"""Заявки, каскадный вызов и звонки: /v2/*.

Сервер — единственный источник правды. Телефоны раз в секунду вызывают /v2/sync: отправляют свои
координаты и получают всё, что их касается. Переходы статусов делает только сервер, поэтому двое
не возьмут одну заявку, а опоздавшее «Принять» получит отказ.

Статус заявки:    SEARCHING → IN_PROGRESS → AWAITING_CODE → COMPLETED
                  SEARCHING → UNANSWERED → OPEN (если человек решил отправить заявку в ленту)
                  Плановая сразу OPEN. Не взяли вовремя — диспетчер звонит по очереди, а она остаётся в ленте
                  OPEN → IN_PROGRESS → …;  отмена → CANCELLED;  волонтёр отказался → OPEN
Состояние звонка: NONE → ACTIVE → ENDED, от статуса заявки не зависит.
"""
import json
import math
import os
import secrets
import threading
import time
import uuid
from functools import wraps

from flask import Blueprint, jsonify, request

import ranking
import voice_ai
from audio_relay import AudioRelay
from db import db_cursor

v2 = Blueprint("v2", __name__, url_prefix="/v2")
relay = AudioRelay()

RING_MS = 15_000             # сколько ждём ответа одного волонтёра
VOLUNTEER_LOST_MS = 8_000    # волонтёр молчит дольше — он не на линии
PLANNED_WAIT_MS = int(float(os.environ.get("PLANNED_WAIT_SEC", "1800")) * 1000)  # ждём, что заявку возьмут сами
PLANNED_SOON_MS = 2 * 3600_000  # до начала осталось меньше — звоним, не дожидаясь
REQUESTER_LOST_MS = 15_000   # звонящий пропал — не будим остальных волонтёров
CALL_LOST_MS = 15_000        # участник разговора пропал — звонок окончен
FEED_OVERDUE_MS = 2 * 3600_000
CODE_MAX_ERRORS = 5
CODE_LOCK_MS = 60_000
DEFAULT_MINUTES = {"URGENT": 30, "PLANNED": 60}
POINTS_PER_HOUR = 10

ROLES = {"REQUESTER", "VOLUNTEER"}
ACTIVE = ("IN_PROGRESS", "AWAITING_CODE")  # волонтёр назначен, помощь не завершена
CATEGORIES = {"GROCERIES", "PHARMACY", "HOUSEHOLD", "ESCORT", "OTHER"}
PROFILE_FIELDS = ("firstName", "lastName", "phone", "address", "needs",
                  "trustedName", "trustedPhone", "organization")

# Один процесс, один замок: проверка и изменение статуса всегда неделимы.
_lock = threading.RLock()
# user_id -> {"seen", "online", "lat", "lon", "test"}; живёт в памяти, после перезапуска придёт заново.
_presence = {}


class ApiError(Exception):
    def __init__(self, status, code):
        super().__init__(code)
        self.status, self.code = status, code


def now_ms():
    return int(time.time() * 1000)


def start(audio_port, host="0.0.0.0"):
    relay.start(audio_port, host)
    with db_cursor() as cur:
        # Ключи звонков живут в памяти: после перезапуска старые разговоры продолжить нельзя.
        cur.execute("UPDATE v2_requests SET call_state = 'ENDED' WHERE call_state = 'ACTIVE'")
        # Базы, созданные до разделения «в работе» и «ждёт код».
        cur.execute("UPDATE v2_requests SET status = 'IN_PROGRESS' WHERE status = 'ACCEPTED'")


def endpoint(path, role=None, auth=True):
    """POST-метод: вход по токену, одна транзакция под общим замком, ошибки в виде {"error": КОД}."""
    def wrap(handler):
        @v2.post(path)
        @wraps(handler)
        def view(**kwargs):
            data = request.get_json(silent=True)
            if not isinstance(data, dict):
                return jsonify({"error": "BAD_REQUEST"}), 400
            try:
                with _lock, db_cursor() as cur:
                    if not auth:
                        return jsonify(handler(cur, data, **kwargs))
                    user = _authenticate(cur)
                    if role and user["role"] != role:
                        raise ApiError(403, "FORBIDDEN")
                    _presence.setdefault(user["id"], {"online": False})["seen"] = now_ms()
                    _advance(cur)
                    body = handler(cur, user, data, **kwargs)
                # Кортеж — ошибка, после которой изменения всё равно надо сохранить (счётчик попыток).
                return (jsonify(body[0]), body[1]) if isinstance(body, tuple) else jsonify(body)
            except ApiError as e:
                return jsonify({"error": e.code}), e.status
        return view
    return wrap


def _authenticate(cur):
    token = request.headers.get("Authorization", "").removeprefix("Bearer ").strip()
    if token:
        cur.execute("SELECT * FROM v2_users WHERE token = %s", (token,))
        row = cur.fetchone()
        if row:
            return row
    raise ApiError(401, "UNAUTHORIZED")


# ---------- Разбор входных данных ----------

def _text(data, key, limit):
    value = data.get(key)
    return value.strip()[:limit] if isinstance(value, str) else ""


def _number(data, key, low, high):
    value = data.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not low <= value <= high:
        return None
    return value


def _location(data):
    lat, lon = _number(data, "lat", -90, 90), _number(data, "lon", -180, 180)
    return None if lat is None or lon is None else (lat, lon, data.get("locationTest") is True)


# ---------- Пользователи ----------

def _profile(data):
    profile = {key: _text(data, key, 300) for key in PROFILE_FIELDS}
    if not profile["firstName"]:
        raise ApiError(400, "NAME_REQUIRED")
    return profile


@endpoint("/register", auth=False)
def register(cur, data):
    role = data.get("role")
    if role not in ROLES:
        raise ApiError(400, "BAD_ROLE")
    profile = _profile(data)
    user_id, token = str(uuid.uuid4()), secrets.token_urlsafe(32)
    cur.execute("INSERT INTO v2_users (id, token, role, profile) VALUES (%s, %s, %s, %s)",
                (user_id, token, role, json.dumps(profile, ensure_ascii=False)))
    return {"id": user_id, "token": token}


@endpoint("/profile")
def update_profile(cur, user, data):
    cur.execute("UPDATE v2_users SET profile = %s WHERE id = %s",
                (json.dumps(_profile(data), ensure_ascii=False), user["id"]))
    return {"ok": True}


def _load_profile(cur, user_id):
    cur.execute("SELECT profile FROM v2_users WHERE id = %s", (user_id,))
    return json.loads(cur.fetchone()["profile"])


def _full_name(profile):
    return f"{profile['firstName']} {profile['lastName']}".strip()


# ---------- Каскад ----------

def _distance(lat1, lon1, lat2, lon2):
    lat1, lon1, lat2, lon2 = map(math.radians, (lat1, lon1, lat2, lon2))
    h = (math.sin((lat2 - lat1) / 2) ** 2
         + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2)
    return 2 * 6_371_000 * math.asin(min(1.0, math.sqrt(h)))


def _seen_within(user_id, ms):
    return now_ms() - _presence.get(user_id, {}).get("seen", 0) <= ms


def _is_online(user_id):
    p = _presence.get(user_id, {})
    return bool(p.get("online")) and "lat" in p and _seen_within(user_id, VOLUNTEER_LOST_MS)


def _experience(cur, category):
    """volunteer_id -> (сколько заявок выполнил, сколько из них этой категории). Только подтверждённые кодом."""
    cur.execute("SELECT volunteer_id, category, COUNT(*) AS n FROM v2_requests "
                "WHERE status = 'COMPLETED' GROUP BY volunteer_id, category")
    result = {}
    for row in cur.fetchall():
        total, same = result.get(row["volunteer_id"], (0, 0))
        result[row["volunteer_id"]] = (total + row["n"], same + (row["n"] if row["category"] == category else 0))
    return result


def _candidate(req, vol_id, metres, experience, busy):
    """metres — для показа; в баллы идёт distance, и только если обе точки настоящие."""
    helped, same = experience.get(vol_id, (0, 0))
    real = not req["location_test"] and not _presence.get(vol_id, {}).get("test")
    return {"id": vol_id, "metres": metres, "distance": metres if real else None,
            "helped": helped, "helpedInCategory": same, "busy": busy}


def _candidates(cur, req):
    """(свободные, лучший первым; есть ли те, кому прямо сейчас звонит кто-то другой)."""
    cur.execute("SELECT volunteer_id FROM v2_offers WHERE request_id = %s", (req["id"],))
    tried = {r["volunteer_id"] for r in cur.fetchall()}
    cur.execute("SELECT volunteer_id FROM v2_offers WHERE outcome = 'RINGING'")
    ringing = {r["volunteer_id"] for r in cur.fetchall()}
    cur.execute("SELECT volunteer_id, call_state, type FROM v2_requests "
                "WHERE status IN ('IN_PROGRESS', 'AWAITING_CODE')")
    helping = cur.fetchall()
    talking = {r["volunteer_id"] for r in helping if r["call_state"] == "ACTIVE"}
    on_the_way = {r["volunteer_id"] for r in helping if r["type"] == "URGENT"}
    cur.execute("SELECT id FROM v2_users WHERE role = 'VOLUNTEER'")
    online = [r["id"] for r in cur.fetchall()
              if r["id"] not in tried and r["id"] not in talking and _is_online(r["id"])]

    experience = _experience(cur, req["category"])
    free = [_candidate(req, v, _distance_to(req, v), experience, v in on_the_way)
            for v in online if v not in ringing]
    free.sort(key=ranking.sort_key)
    return free, any(v in ringing for v in online)


def _set_outcome(cur, offer_id, outcome):
    cur.execute("UPDATE v2_offers SET outcome = %s WHERE id = %s AND outcome = 'RINGING'",
                (outcome, offer_id))


def _ringing_offer(cur, request_id):
    cur.execute("SELECT * FROM v2_offers WHERE request_id = %s AND outcome = 'RINGING'", (request_id,))
    return cur.fetchone()


def _stop_search(cur, request_id, status):
    cur.execute("UPDATE v2_offers SET outcome = 'CANCELLED' WHERE request_id = %s AND outcome = 'RINGING'",
                (request_id,))
    cur.execute("UPDATE v2_requests SET status = %s WHERE id = %s AND status = 'SEARCHING'",
                (status, request_id))


def _dispatch_at(req):
    """Когда диспетчер начнёт звонить по плановой заявке, если её никто не взял."""
    return max(req["created_at"], min(req["created_at"] + PLANNED_WAIT_MS, req["scheduled_at"] - PLANNED_SOON_MS))


def _dispatching(req):
    if req["type"] == "PLANNED":
        return req["status"] == "OPEN" and _dispatch_at(req) <= now_ms() < req["scheduled_at"]
    return req["status"] == "SEARCHING"


def _ring_next(cur, req):
    """Звонит следующему, если прошлый вызов закончился. False — звонить больше некому."""
    now = now_ms()
    offer = _ringing_offer(cur, req["id"])
    if offer:
        if now >= offer["expires_at"]:
            _set_outcome(cur, offer["id"], "NO_ANSWER")
        elif not _is_online(offer["volunteer_id"]):
            _set_outcome(cur, offer["id"], "UNREACHABLE")
        else:
            return True
    free, someone_ringing = _candidates(cur, req)
    if free:
        cur.execute("INSERT INTO v2_offers (id, request_id, volunteer_id, outcome, distance_m, "
                    "created_at, expires_at) VALUES (%s, %s, %s, 'RINGING', %s, %s, %s)",
                    (str(uuid.uuid4()), req["id"], free[0]["id"], free[0]["metres"], now, now + RING_MS))
    # Иначе ждём: последнему подходящему волонтёру сейчас звонят по другой заявке.
    return bool(free) or someone_ringing


def _end_call(cur, req):
    cur.execute("UPDATE v2_requests SET call_state = 'ENDED' WHERE id = %s AND call_state = 'ACTIVE'",
                (req["id"],))
    relay.close(req["room_id"])


def _advance(cur):
    """Двигает всё, что зависит от времени. Вызывается при каждом обращении любого телефона."""
    cur.execute("SELECT * FROM v2_requests WHERE call_state = 'ACTIVE'")
    for req in cur.fetchall():
        if not all(_seen_within(u, CALL_LOST_MS) for u in (req["requester_id"], req["volunteer_id"])):
            _end_call(cur, req)

    cur.execute("SELECT * FROM v2_requests WHERE status = 'SEARCHING' ORDER BY created_at")
    for req in cur.fetchall():
        if not _seen_within(req["requester_id"], REQUESTER_LOST_MS):
            _stop_search(cur, req["id"], "CANCELLED")
        elif not _ring_next(cur, req):
            _stop_search(cur, req["id"], "UNANSWERED")

    # Плановые — после срочных. Человеку не нужно держать приложение открытым, заявку могут взять и из ленты.
    # Каждому звоним один раз; кто выйдет на линию позже, тоже получит вызов.
    cur.execute("SELECT * FROM v2_requests WHERE status = 'OPEN' AND type = 'PLANNED' ORDER BY scheduled_at")
    for req in cur.fetchall():
        if _dispatching(req):
            _ring_next(cur, req)
        else:
            offer = _ringing_offer(cur, req["id"])
            if offer:
                _set_outcome(cur, offer["id"], "CANCELLED")  # время помощи уже наступило


# ---------- Что видит каждый участник ----------

def _public(req, profile):
    """Видно любому волонтёру: без фамилии, телефона, адреса и точных координат."""
    return {
        "id": req["id"], "type": req["type"], "category": req["category"],
        "description": req["description"], "scheduledAt": req["scheduled_at"],
        "durationMin": req["duration_min"], "status": req["status"], "callState": req["call_state"],
        "createdAt": req["created_at"], "requesterName": profile["firstName"],
        "locationTest": req["location_test"],
    }


def _distance_to(req, user_id):
    p = _presence.get(user_id, {})
    return _distance(req["lat"], req["lon"], p["lat"], p["lon"]) if "lat" in p else None


def _view(cur, req, user):
    """Заявка глазами её участника. Код подтверждения получает только человек, которому помогают."""
    requester = _load_profile(cur, req["requester_id"])
    body = _public(req, requester)
    is_requester = req["requester_id"] == user["id"]
    active = req["status"] in ACTIVE
    if req["volunteer_id"]:
        volunteer = _load_profile(cur, req["volunteer_id"])
        body["volunteerName"] = _full_name(volunteer)
        body["volunteerOrganization"] = volunteer["organization"]
    if is_requester or active:
        body["requesterName"] = _full_name(requester)
        body["requesterLat"], body["requesterLon"] = req["lat"], req["lon"]
    if active:
        # Координаты обоих и контакты открыты только на время помощи.
        mine = _presence.get(req["requester_id"], {})
        if "lat" in mine:
            body["requesterLat"], body["requesterLon"] = mine["lat"], mine["lon"]
            body["locationTest"] = mine["test"]
        theirs = _presence.get(req["volunteer_id"], {})
        if "lat" in theirs:
            body["volunteerLat"], body["volunteerLon"] = theirs["lat"], theirs["lon"]
            body["locationTest"] = body["locationTest"] or theirs["test"]
            body["distanceM"] = _distance(body["requesterLat"], body["requesterLon"],
                                          theirs["lat"], theirs["lon"])
        other = req["volunteer_id"] if is_requester else req["requester_id"]
        body["peerSilentMs"] = now_ms() - _presence.get(other, {}).get("seen", req["created_at"])
        body["volunteerPhone"] = volunteer["phone"]
        body["requesterPhone"] = requester["phone"]
        body["requesterAddress"] = requester["address"]
        body["requesterNeeds"] = requester["needs"]
        body["trustedName"] = requester["trustedName"]
        body["trustedPhone"] = requester["trustedPhone"]
        if is_requester and req["status"] == "AWAITING_CODE":
            body["code"] = req["code"]
    if req["call_state"] == "ACTIVE":
        key = relay.key_for(req["room_id"], user["id"])
        if key:
            body["roomId"], body["audioKey"], body["audioPort"] = req["room_id"], key, relay.port
    if is_requester:
        cur.execute("SELECT * FROM v2_offers WHERE request_id = %s ORDER BY created_at", (req["id"],))
        offers = cur.fetchall()
        body["attempts"] = [{
            "id": o["id"],
            "volunteerId": o["volunteer_id"],
            "volunteerName": _load_profile(cur, o["volunteer_id"])["firstName"],
            "distanceM": o["distance_m"], "outcome": o["outcome"],
            "leftMs": max(0, o["expires_at"] - now_ms()),
        } for o in offers]
        dispatching = _dispatching(req)
        if req["type"] == "PLANNED" and req["status"] == "OPEN" and not dispatching:
            body["dispatchInMs"] = max(0, _dispatch_at(req) - now_ms())
        if dispatching or offers and req["status"] not in ("COMPLETED", "CANCELLED"):
            waiting = _candidates(cur, req)[0] if dispatching else []
            body["candidatesLeft"] = len(waiting)
            body["queue"] = _queue(cur, req, offers, waiting)
    return body


def _queue(cur, req, offers, waiting):
    """Очередь целиком: кому уже звонили, затем кто следующий. Нужна, чтобы порядок можно было объяснить."""
    experience = _experience(cur, req["category"])
    called = [(_candidate(req, o["volunteer_id"], o["distance_m"], experience, False), o["outcome"]) for o in offers]
    result = []
    for c, state in called + [(c, "WAITING") for c in waiting]:
        item = {"volunteerId": c["id"], "volunteerName": _load_profile(cur, c["id"])["firstName"],
                "helped": c["helped"], "helpedInCategory": c["helpedInCategory"], "busy": c["busy"], "state": state}
        if c["distance"] is not None:
            item["distanceM"] = c["distance"]
        result.append(item)
    return result


def _snapshot(cur, user):
    cur.execute("SELECT * FROM v2_requests WHERE requester_id = %s OR volunteer_id = %s "
                "ORDER BY created_at DESC LIMIT 50", (user["id"], user["id"]))
    result = {"requests": [_view(cur, r, user) for r in cur.fetchall()]}
    if user["role"] != "VOLUNTEER":
        return result

    cur.execute("SELECT * FROM v2_requests WHERE status = 'OPEN' "
                "AND (scheduled_at = 0 OR scheduled_at > %s)", (now_ms() - FEED_OVERDUE_MS,))
    feed = []
    for req in cur.fetchall():
        item = _public(req, _load_profile(cur, req["requester_id"]))
        dist = _distance_to(req, user["id"])
        if dist is not None:
            item["distanceM"] = round(dist / 100) * 100  # точное место до принятия не раскрываем
        feed.append(item)
    feed.sort(key=lambda i: (i["type"] != "URGENT", i.get("distanceM", math.inf)))
    result["feed"] = feed

    cur.execute("SELECT * FROM v2_offers WHERE volunteer_id = %s AND outcome = 'RINGING'", (user["id"],))
    offer = cur.fetchone()
    if offer:
        req = _get(cur, offer["request_id"])
        body = _public(req, _load_profile(cur, req["requester_id"]))
        body["distanceM"] = offer["distance_m"]
        # Особенности видит только тот, кому звонят: он решает, сможет ли помочь.
        body["requesterNeeds"] = _load_profile(cur, req["requester_id"])["needs"]
        body["locationTest"] = req["location_test"] or _presence[user["id"]]["test"]
        result["offer"] = {"id": offer["id"], "leftMs": max(0, offer["expires_at"] - now_ms()),
                           "request": body}

    # Статистика считается по завершённым заявкам, а не копится в счётчике: начислить дважды невозможно.
    cur.execute("SELECT COUNT(*) AS helped, COALESCE(SUM(duration_min), 0) AS minutes "
                "FROM v2_requests WHERE volunteer_id = %s AND status = 'COMPLETED'", (user["id"],))
    row = cur.fetchone()
    result["stats"] = {"helped": row["helped"], "minutes": int(row["minutes"]),
                       "points": int(row["minutes"]) * POINTS_PER_HOUR // 60}
    return result


def _get(cur, request_id):
    cur.execute("SELECT * FROM v2_requests WHERE id = %s", (request_id,))
    row = cur.fetchone()
    if not row:
        raise ApiError(404, "NOT_FOUND")
    return row


def _get_own(cur, request_id, user, side):
    req = _get(cur, request_id)
    if req[f"{side}_id"] != user["id"]:
        raise ApiError(404, "NOT_FOUND")
    return req


# ---------- Методы ----------

@endpoint("/sync")
def sync(cur, user, data):
    p = _presence[user["id"]]
    p["online"] = user["role"] == "VOLUNTEER" and data.get("online") is True
    loc = _location(data)
    if loc:
        p["lat"], p["lon"], p["test"] = loc
    _advance(cur)
    return _snapshot(cur, user)


@endpoint("/requests", role="REQUESTER")
def create_request(cur, user, data):
    """id придумывает телефон: если ответ потерялся и он повторил запрос, второй заявки не будет."""
    try:
        request_id = str(uuid.UUID(str(data.get("id"))))
    except ValueError:
        raise ApiError(400, "BAD_ID") from None
    cur.execute("SELECT * FROM v2_requests WHERE id = %s", (request_id,))
    existing = cur.fetchone()
    if existing:
        return _view(cur, _get_own(cur, request_id, user, "requester"), user)

    kind, category, loc = data.get("type"), data.get("category"), _location(data)
    if kind not in DEFAULT_MINUTES or category not in CATEGORIES or not loc:
        raise ApiError(400, "BAD_REQUEST")
    scheduled_at = 0
    if kind == "PLANNED":
        scheduled_at = _number(data, "scheduledAt", now_ms() - 5 * 60_000, now_ms() + 366 * 86_400_000)
        if scheduled_at is None:
            raise ApiError(400, "BAD_TIME")
    # Человек один: второй вызов одновременно с первым он принять не сможет.
    if kind == "URGENT":
        cur.execute("SELECT id FROM v2_requests WHERE requester_id = %s AND status = 'SEARCHING'",
                    (user["id"],))
        for old in cur.fetchall():
            _stop_search(cur, old["id"], "CANCELLED")
    minutes = _number(data, "durationMin", 5, 480) or DEFAULT_MINUTES[kind]
    cur.execute(
        "INSERT INTO v2_requests (id, type, category, description, scheduled_at, duration_min, status, "
        "call_state, requester_id, room_id, code, lat, lon, location_test, created_at) "
        "VALUES (%s, %s, %s, %s, %s, %s, %s, 'NONE', %s, %s, %s, %s, %s, %s, %s)",
        (request_id, kind, category, _text(data, "description", 500), int(scheduled_at), int(minutes),
         "SEARCHING" if kind == "URGENT" else "OPEN", user["id"], str(uuid.uuid4()),
         f"{secrets.randbelow(10_000):04d}", *loc, now_ms()))
    _advance(cur)
    return _view(cur, _get(cur, request_id), user)


@endpoint("/requests/<request_id>/cancel", role="REQUESTER")
def cancel_request(cur, user, data, request_id):
    req = _get_own(cur, request_id, user, "requester")
    if req["status"] == "COMPLETED":
        raise ApiError(409, "WRONG_STATUS")
    _stop_search(cur, request_id, "CANCELLED")
    _end_call(cur, req)
    cur.execute("UPDATE v2_requests SET status = 'CANCELLED' WHERE id = %s", (request_id,))
    return _view(cur, _get(cur, request_id), user)


@endpoint("/requests/<request_id>/publish", role="REQUESTER")
def publish_request(cur, user, data, request_id):
    """Никто не ответил на срочный вызов: отправить его в общую ленту."""
    _get_own(cur, request_id, user, "requester")
    cur.execute("UPDATE v2_requests SET status = 'OPEN' WHERE id = %s AND status = 'UNANSWERED' "
                "RETURNING *", (request_id,))
    row = cur.fetchone()
    if not row:
        raise ApiError(409, "WRONG_STATUS")
    return _view(cur, row, user)


@endpoint("/requests/<request_id>/take", role="VOLUNTEER")
def take_request(cur, user, data, request_id):
    req = _get(cur, request_id)
    if req["status"] in ACTIVE and req["volunteer_id"] == user["id"]:
        return _view(cur, req, user)  # повтор после потерянного ответа
    cur.execute("UPDATE v2_requests SET status = 'IN_PROGRESS', volunteer_id = %s "
                "WHERE id = %s AND status = 'OPEN' RETURNING *", (user["id"], request_id))
    row = cur.fetchone()
    if not row:
        raise ApiError(409, "ALREADY_TAKEN")
    offer = _ringing_offer(cur, request_id)
    if offer:
        _set_outcome(cur, offer["id"], "CANCELLED")  # заявку взяли из ленты, пока звонили другому
    return _view(cur, row, user)


@endpoint("/requests/<request_id>/release", role="VOLUNTEER")
def release_request(cur, user, data, request_id):
    """Волонтёр не сможет помочь: заявка возвращается в ленту с новым кодом."""
    req = _get_own(cur, request_id, user, "volunteer")
    if req["status"] not in ACTIVE:
        raise ApiError(409, "WRONG_STATUS")
    _end_call(cur, req)
    cur.execute("UPDATE v2_requests SET status = 'OPEN', volunteer_id = NULL, code = %s, code_errors = 0 "
                "WHERE id = %s", (f"{secrets.randbelow(10_000):04d}", request_id))
    # Отказался сам: диспетчер не должен тут же позвонить ему по этой же заявке.
    cur.execute("SELECT id FROM v2_offers WHERE request_id = %s AND volunteer_id = %s", (request_id, user["id"]))
    offer = cur.fetchone()
    if offer:
        cur.execute("UPDATE v2_offers SET outcome = 'DECLINED' WHERE id = %s", (offer["id"],))
    else:
        cur.execute("INSERT INTO v2_offers (id, request_id, volunteer_id, outcome, distance_m, created_at, expires_at) "
                    "VALUES (%s, %s, %s, 'DECLINED', %s, %s, %s)",
                    (str(uuid.uuid4()), request_id, user["id"], _distance_to(req, user["id"]) or 0, now_ms(), now_ms()))
    return {"ok": True}


@endpoint("/requests/<request_id>/finish", role="VOLUNTEER")
def finish_request(cur, user, data, request_id):
    """Волонтёр сделал работу: теперь получатель видит код и может его назвать."""
    req = _get_own(cur, request_id, user, "volunteer")
    if req["status"] not in ACTIVE:
        raise ApiError(409, "WRONG_STATUS")
    _end_call(cur, req)
    cur.execute("UPDATE v2_requests SET status = 'AWAITING_CODE' WHERE id = %s RETURNING *", (request_id,))
    return _view(cur, cur.fetchone(), user)


@endpoint("/requests/<request_id>/confirm", role="VOLUNTEER")
def confirm_request(cur, user, data, request_id):
    req = _get_own(cur, request_id, user, "volunteer")
    if req["status"] == "COMPLETED":
        return _view(cur, req, user)  # повтор безопасен: статистика не изменится
    if req["status"] != "AWAITING_CODE":
        raise ApiError(409, "WRONG_STATUS")
    if now_ms() < req["code_locked_until"]:
        raise ApiError(429, "CODE_LOCKED")
    if not secrets.compare_digest(_text(data, "code", 10).encode(), req["code"].encode()):
        errors = req["code_errors"] + 1
        locked = errors >= CODE_MAX_ERRORS
        cur.execute("UPDATE v2_requests SET code_errors = %s, code_locked_until = %s WHERE id = %s",
                    (0 if locked else errors, now_ms() + CODE_LOCK_MS if locked else 0, request_id))
        return {"error": "CODE_LOCKED" if locked else "WRONG_CODE"}, 429 if locked else 400
    _end_call(cur, req)
    cur.execute("UPDATE v2_requests SET status = 'COMPLETED' WHERE id = %s RETURNING *", (request_id,))
    return _view(cur, cur.fetchone(), user)


@endpoint("/requests/<request_id>/end-call")
def end_call(cur, user, data, request_id):
    req = _get(cur, request_id)
    if user["id"] not in (req["requester_id"], req["volunteer_id"]):
        raise ApiError(404, "NOT_FOUND")
    _end_call(cur, req)
    return {"ok": True}


def _own_offer(cur, offer_id, user):
    cur.execute("SELECT * FROM v2_offers WHERE id = %s AND volunteer_id = %s", (offer_id, user["id"]))
    offer = cur.fetchone()
    if not offer:
        raise ApiError(404, "NOT_FOUND")
    return offer


@endpoint("/offers/<offer_id>/accept", role="VOLUNTEER")
def accept_offer(cur, user, data, offer_id):
    offer = _own_offer(cur, offer_id, user)
    if offer["outcome"] == "ACCEPTED":
        return _view(cur, _get_own(cur, offer["request_id"], user, "volunteer"), user)
    if offer["outcome"] != "RINGING":
        raise ApiError(409, "OFFER_GONE")  # 15 секунд прошли или вызов отменён
    # По срочному вызову человек ждёт у телефона. По плановой заявке он мог закрыть приложение: созвонятся позже.
    cur.execute("UPDATE v2_requests SET status = 'IN_PROGRESS', volunteer_id = %s, "
                "call_state = CASE type WHEN 'URGENT' THEN 'ACTIVE' ELSE 'NONE' END "
                "WHERE id = %s AND status IN ('SEARCHING', 'OPEN') RETURNING *", (user["id"], offer["request_id"]))
    req = cur.fetchone()
    if not req:
        raise ApiError(409, "OFFER_GONE")
    _set_outcome(cur, offer_id, "ACCEPTED")
    if req["type"] == "URGENT":
        relay.open(req["room_id"], req["requester_id"], user["id"])
    return _view(cur, req, user)


@endpoint("/offers/<offer_id>/decline", role="VOLUNTEER")
def decline_offer(cur, user, data, offer_id):
    _own_offer(cur, offer_id, user)
    _set_outcome(cur, offer_id, "DECLINED")
    _advance(cur)
    return {"ok": True}


@v2.post("/voice")
def voice():
    """Разбор фразы голосового помощника. Без общего замка: ответ ИИ ждём секунды, остальные работают."""
    with db_cursor() as cur:
        try:
            _authenticate(cur)
        except ApiError as e:
            return jsonify({"error": e.code}), e.status
    data = request.get_json(silent=True)
    phrase = _text(data, "phrase", 500) if isinstance(data, dict) else ""
    if not phrase:
        return jsonify({"error": "BAD_REQUEST"}), 400
    result = voice_ai.parse(phrase, _text(data, "now", 60))
    return jsonify(result) if result else (jsonify({"error": "AI_UNAVAILABLE"}), 503)
