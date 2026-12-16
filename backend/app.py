import logging
import math
import os
import random
import socket
import string

import numpy as np
from flask import Flask, jsonify, request
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import accuracy_score, roc_auc_score
from sklearn.model_selection import train_test_split

import requests_api
from db import db_cursor, init_db

app = Flask(__name__)
app.register_blueprint(requests_api.v2)

# Ближе этого расстояния считаем, что волонтёр и заявка в одном районе.
NEARBY_KM = 3.0

# Признаки: [same_district, is_online, helped_norm, is_scheduled_later, is_pharmacy_or_groceries]
X_SEED = np.array([
    [1, 1, 0.8, 0, 1],
    [1, 1, 0.5, 1, 1],
    [1, 0, 0.7, 1, 0],
    [0, 1, 0.9, 0, 1],
    [0, 1, 0.3, 1, 0],
    [0, 0, 0.2, 0, 0],
    [1, 1, 0.4, 0, 0],
    [1, 0, 0.6, 1, 1],
    [0, 1, 0.6, 0, 1],
    [0, 0, 0.1, 1, 0],
    [1, 1, 1.0, 1, 1],
    [0, 0, 0.4, 1, 1],
    [1, 1, 0.2, 0, 1],
    [0, 1, 0.1, 0, 0],
    [1, 0, 0.9, 0, 1],
    [0, 0, 0.0, 1, 0],
])
y_SEED = np.array([1, 1, 1, 1, 0, 0, 1, 0, 1, 0, 1, 0, 1, 0, 0, 0])

model = LogisticRegression()
METRICS = {"accuracy": 0.0, "roc_auc": 0.0}


def parse_coords(value):
    """«43.238,76.889» → (lat, lon); для названия района — None."""
    try:
        lat, lon = (float(part) for part in (value or "").split(","))
    except ValueError:
        return None
    return (lat, lon) if abs(lat) <= 90 and abs(lon) <= 180 else None


def is_same_district(a, b):
    """Приложение присылает координаты вместо района — их сравниваем по расстоянию."""
    pa, pb = parse_coords(a), parse_coords(b)
    if pa and pb:
        lat1, lon1, lat2, lon2 = map(math.radians, (*pa, *pb))
        h = (math.sin((lat2 - lat1) / 2) ** 2
             + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2)
        return 2 * 6371 * math.asin(math.sqrt(h)) <= NEARBY_KM
    return (a or "").strip().lower() == (b or "").strip().lower()


def build_features(volunteer, call_district, help_type, scheduled_for):
    same_district = 1.0 if is_same_district(volunteer.get("district"), call_district) else 0.0
    is_online = 1.0 if volunteer.get("is_online") else 0.0
    helped = float(volunteer.get("helped_count") or 0)
    helped_norm = min(helped / 10.0, 1.0)
    sched = (scheduled_for or "").strip().lower()
    is_later = 0.0 if ("сейчас" in sched or "now" in sched or sched == "") else 1.0
    htype = (help_type or "").strip().lower()
    is_errand = 1.0 if htype in ("pharmacy", "groceries", "pickup", "аптека", "магазин") else 0.0
    return np.array([[same_district, is_online, helped_norm, is_later, is_errand]])


def explain_match(volunteer, call_district, help_type):
    reasons = []
    if is_same_district(volunteer.get("district"), call_district):
        reasons.append("рядом с вами")
    if volunteer.get("is_online"):
        reasons.append("сейчас на линии")
    helped = int(volunteer.get("helped_count") or 0)
    if helped > 0:
        reasons.append(f"помог уже {helped} раз(а)")
    if not reasons:
        reasons.append("резервный кандидат по списку")
    return " · ".join(reasons)


def train_ranker():
    X_train, X_test, y_train, y_test = train_test_split(
        X_SEED, y_SEED, test_size=0.25, random_state=42, stratify=y_SEED
    )
    model.fit(X_train, y_train)
    preds = model.predict(X_test)
    probs = model.predict_proba(X_test)[:, 1]
    METRICS["accuracy"] = round(float(accuracy_score(y_test, preds)), 3)
    try:
        METRICS["roc_auc"] = round(float(roc_auc_score(y_test, probs)), 3)
    except ValueError:
        METRICS["roc_auc"] = 0.0


def generate_pin():
    return "".join(random.choices(string.digits, k=5))


@app.get("/health")
def health():
    with db_cursor() as cur:
        cur.execute("SELECT 1 AS ok")
        cur.fetchone()
    return jsonify({"status": "ok", "ml_metrics": METRICS})


@app.get("/volunteers")
def list_volunteers():
    with db_cursor() as cur:
        cur.execute("SELECT * FROM volunteers ORDER BY id ASC")
        rows = cur.fetchall()
    return jsonify(rows)


@app.post("/volunteers")
def create_volunteer():
    data = request.get_json(force=True) or {}
    name = (data.get("name") or "").strip()
    if not name:
        return jsonify({"error": "name is required"}), 400
    district = (data.get("district") or "Центр").strip()
    route_note = (data.get("route_note") or "").strip()

    with db_cursor() as cur:
        cur.execute(
            """
            INSERT INTO volunteers (name, district, route_note, is_online, helped_count, last_event)
            VALUES (%s, %s, %s, TRUE, 0, 'Аккаунт создан')
            RETURNING *
            """,
            (name, district, route_note),
        )
        row = cur.fetchone()
    return jsonify(row), 201


@app.post("/volunteers/<int:vol_id>/status")
def update_volunteer_status(vol_id):
    data = request.get_json(force=True) or {}
    is_online = bool(data.get("is_online", True))
    last_event = (data.get("last_event") or ("На линии" if is_online else "Не в сети")).strip()
    # Координаты необязательны: если их не прислали, оставляем прежние.
    district = (data.get("district") or "").strip() or None
    route_note = (data.get("route_note") or "").strip() or None
    # Имя защищает чужой профиль: после смены сервера сохранённый в телефоне id может принадлежать другому.
    name = (data.get("name") or "").strip() or None

    with db_cursor() as cur:
        cur.execute(
            """
            UPDATE volunteers
            SET is_online = %s, last_event = %s,
                district = COALESCE(%s, district),
                route_note = COALESCE(%s, route_note)
            WHERE id = %s AND name = COALESCE(%s, name)
            RETURNING *
            """,
            (is_online, last_event, district, route_note, vol_id, name),
        )
        row = cur.fetchone()
        if not row:
            return jsonify({"error": "volunteer not found"}), 404
    return jsonify(row)


@app.post("/calls")
def create_call():
    data = request.get_json(force=True) or {}
    requester_name = (data.get("requester_name") or "Гость").strip()
    help_type = (data.get("help_type") or "accompaniment").strip()
    district = (data.get("district") or "Центр").strip()
    scheduled_for = (data.get("scheduled_for") or "Сейчас").strip()
    notes = (data.get("notes") or "").strip()

    with db_cursor() as cur:
        cur.execute("SELECT * FROM volunteers")
        vols = cur.fetchall()

        ranked = []
        for v in vols:
            feats = build_features(v, district, help_type, scheduled_for)
            score = float(model.predict_proba(feats)[0][1])
            ranked.append({
                "volunteer": v,
                "match_score": round(score, 3),
                "reason": explain_match(v, district, help_type),
            })

        ranked.sort(key=lambda item: item["match_score"], reverse=True)
        best_score = ranked[0]["match_score"] if ranked else 0.15
        help_chance = max(10, min(99, int(round(best_score * 100))))

        pin = generate_pin()
        cur.execute(
            """
            INSERT INTO help_calls
                (requester_name, help_type, district, scheduled_for, notes, status, confirm_code, help_chance)
            VALUES (%s, %s, %s, %s, %s, 'OPEN', %s, %s)
            RETURNING *
            """,
            (requester_name, help_type, district, scheduled_for, notes, pin, help_chance),
        )
        call_row = cur.fetchone()

    advice = (
        "Высокий шанс отклика — есть подходящие волонтёры."
        if help_chance >= 65
        else "Шанс отклика средний — попробуйте расширить время или район."
    )
    return jsonify({
        "call": call_row,
        "help_chance_percent": help_chance,
        "advice": advice,
        "ranked_volunteers": ranked,
        "ml_metrics": METRICS,
    }), 201


@app.post("/calls/<int:call_id>/accept")
def accept_call(call_id):
    data = request.get_json(force=True) or {}
    vol_id = data.get("volunteer_id")
    if not vol_id:
        return jsonify({"error": "volunteer_id is required"}), 400

    with db_cursor() as cur:
        cur.execute(
            """
            UPDATE help_calls
            SET volunteer_id = %s, status = 'ACCEPTED'
            WHERE id = %s
            RETURNING *
            """,
            (vol_id, call_id),
        )
        call_row = cur.fetchone()
        if not call_row:
            return jsonify({"error": "call not found"}), 404
    return jsonify(call_row)


@app.post("/calls/<int:call_id>/confirm")
def confirm_call_by_pin(call_id):
    data = request.get_json(force=True) or {}
    code = (data.get("confirm_code") or "").strip()
    if not code:
        return jsonify({"error": "confirm_code is required"}), 400

    with db_cursor() as cur:
        cur.execute("SELECT * FROM help_calls WHERE id = %s", (call_id,))
        call_row = cur.fetchone()
        if not call_row:
            return jsonify({"error": "call not found"}), 404
        if call_row["is_confirmed"]:
            return jsonify({"error": "already confirmed"}), 409
        if call_row["confirm_code"] != code:
            return jsonify({"error": "invalid pin code"}), 400

        vol_id = call_row["volunteer_id"]
        if not vol_id:
            return jsonify({"error": "no volunteer assigned to call"}), 400

        cur.execute(
            """
            UPDATE help_calls
            SET is_confirmed = TRUE, status = 'COMPLETED'
            WHERE id = %s
            RETURNING *
            """,
            (call_id,),
        )
        updated_call = cur.fetchone()

        cur.execute(
            """
            UPDATE volunteers
            SET helped_count = helped_count + 1,
                last_event = %s
            WHERE id = %s
            RETURNING *
            """,
            (f"Подтверждена помощь по заявке #{call_id}", vol_id),
        )
        updated_vol = cur.fetchone()

    return jsonify({
        "confirmed": True,
        "call": updated_call,
        "volunteer": updated_vol,
    })


def local_ip():
    """IP компьютера в текущей сети. connect() для UDP ничего не отправляет."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        try:
            sock.connect(("192.0.2.1", 9))
            return sock.getsockname()[0]
        except OSError:
            return None


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8080"))
    print("База данных:", init_db())
    train_ranker()
    print("ML ranker metrics:", METRICS)
    print(f"Адрес для приложения: {local_ip() or 'нет сети'}:{port}", flush=True)
    # Режим отладки позволяет выполнять код по сети, поэтому включается только явно и только локально.
    debug = os.environ.get("FLASK_DEBUG") == "1"
    host = "127.0.0.1" if debug else "0.0.0.0"
    # В режиме отладки Flask запускает процесс дважды, голосовой порт нужен только рабочему.
    if not debug or os.environ.get("WERKZEUG_RUN_MAIN") == "true":
        requests_api.start(int(os.environ.get("AUDIO_PORT", "47810")), host)
        print(f"Голос: UDP-порт {requests_api.relay.port}", flush=True)
    # Телефоны обращаются раз в секунду: обычный журнал запросов забил бы консоль.
    logging.getLogger("werkzeug").setLevel(logging.WARNING)
    app.run(host=host, port=port, debug=debug, threaded=True)
