"""Тесты заявок, каскада и пересылки голоса: .venv/bin/python -m unittest test_requests_api"""
import os
import socket
import tempfile
import threading
import unittest
import uuid
from unittest import mock

from flask import Flask

import db
import ranking
import requests_api as api
import voice_ai


class Client:
    def __init__(self, test, role, name, lat=43.0, **profile):
        self.http, self.lat = test.app.test_client(), lat
        body = self.http.post("/v2/register", json={"role": role, "firstName": name, **profile}).get_json()
        self.id, self.headers = body["id"], {"Authorization": f"Bearer {body['token']}"}

    def post(self, path, **data):
        r = self.http.post("/v2" + path, json=data, headers=self.headers)
        return r.status_code, r.get_json()

    def sync(self, online=True):
        return self.post("/sync", lat=self.lat, lon=76.0, online=online)[1]

    def create(self, kind="URGENT", **extra):
        data = {"id": str(uuid.uuid4()), "type": kind, "category": "PHARMACY", "lat": 43.0, "lon": 76.0, **extra}
        if kind == "PLANNED":
            data.setdefault("scheduledAt", api.now_ms() + 86_400_000)
        return self.post("/requests", **data)[1]


class RequestsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        db._backend, db.SQLITE_PATH = "sqlite", os.path.join(self.tmp.name, "t.db")
        with db.db_cursor() as cur:
            for s in db.SCHEMA:
                cur.execute(s.format(pk="INTEGER PRIMARY KEY AUTOINCREMENT"))
        api._presence.clear()
        self.now = 1_800_000_000_000
        self._real_now, api.now_ms = api.now_ms, lambda: self.now
        self.app = Flask(__name__)
        self.app.register_blueprint(api.v2)
        self.human = Client(self, "REQUESTER", "Анна", lastName="Ли", phone="+7700", address="Абая 1")

    def tearDown(self):
        api.now_ms = self._real_now
        self.tmp.cleanup()

    def volunteers(self, *lats):
        result = [Client(self, "VOLUNTEER", f"В{i}", lat) for i, lat in enumerate(lats)]
        for v in result:
            v.sync()
        return result

    def mine(self):
        return self.human.sync()["requests"][0]

    def test_cascade_nearest_decline_timeout_accept(self):
        far, near, mid = self.volunteers(43.03, 43.001, 43.01)
        self.human.create()
        offer = near.sync()["offer"]
        self.assertNotIn("offer", far.sync())
        near.post(f"/offers/{offer['id']}/decline")
        offer = mid.sync()["offer"]
        for _ in range(3):  # все на связи, но второй не отвечает
            self.now += 5_000
            for c in (self.human, near, mid, far):
                c.sync()
        self.assertNotIn("offer", mid.sync())
        self.assertEqual((409, {"error": "OFFER_GONE"}), mid.post(f"/offers/{offer['id']}/accept"))
        status, body = far.post(f"/offers/{far.sync()['offer']['id']}/accept")
        self.assertEqual((200, "IN_PROGRESS", "ACTIVE"), (status, body["status"], body["callState"]))
        self.assertEqual(["DECLINED", "NO_ANSWER", "ACCEPTED"], [a["outcome"] for a in self.mine()["attempts"]])

    def complete(self, vol, category="PHARMACY"):
        self.now += 1  # заявки сортируются по времени создания, а часы здесь стоят
        req = self.human.create("PLANNED", category=category)
        vol.post(f"/requests/{req['id']}/take")
        vol.post(f"/requests/{req['id']}/finish")
        self.assertEqual(200, vol.post(f"/requests/{req['id']}/confirm", code=self.mine()["code"])[0])

    def test_experienced_volunteer_is_called_before_nearest(self):
        near, skilled = self.volunteers(43.001, 43.01)
        for _ in range(3):
            self.complete(skilled)
        self.now += 1
        self.human.create()
        self.assertIn("offer", skilled.sync())
        self.assertNotIn("offer", near.sync())
        queue = self.mine()["queue"]
        self.assertEqual([("В1", 3, 3, "RINGING"), ("В0", 0, 0, "WAITING")],
                         [(q["volunteerName"], q["helped"], q["helpedInCategory"], q["state"]) for q in queue])

    def test_test_coordinates_do_not_count_as_near(self):
        fake, real = self.volunteers(43.0, 43.02)
        fake.post("/sync", lat=43.0, lon=76.0, online=True, locationTest=True)
        self.human.create()
        self.assertIn("offer", real.sync())
        self.assertNotIn("distanceM", self.mine()["queue"][1])

    def test_third_phone_joins_running_cascade(self):
        first, = self.volunteers(43.001)
        self.human.create()
        second = Client(self, "VOLUNTEER", "Новый", 43.002)
        second.sync()
        self.assertEqual(["RINGING", "WAITING"], [q["state"] for q in self.mine()["queue"]])
        first.post(f"/offers/{first.sync()['offer']['id']}/decline")
        self.assertIn("offer", second.sync())

    def beat(self, *volunteers, ms=0):
        self.now += ms
        for v in volunteers:
            v.sync()

    def test_planned_waits_in_feed_before_calling(self):
        vol, = self.volunteers(43.0)
        req = self.human.create("PLANNED")
        self.assertEqual(("OPEN", api.PLANNED_WAIT_MS), (req["status"], req["dispatchInMs"]))
        body = vol.sync()
        self.assertEqual(req["id"], body["feed"][0]["id"])
        self.assertNotIn("offer", body)
        self.beat(vol, ms=api.PLANNED_WAIT_MS - 1)
        self.assertNotIn("offer", vol.sync())
        self.beat(vol, ms=1)
        # Человек давно закрыл приложение, а заявка всё ещё видна и в ленте.
        self.assertEqual(req["id"], vol.sync()["offer"]["request"]["id"])
        self.assertEqual(req["id"], vol.sync()["feed"][0]["id"])

    def test_planned_cascade_one_by_one_then_stays_in_feed(self):
        near, far = self.volunteers(43.001, 43.02)
        self.human.create("PLANNED")
        self.beat(near, far, ms=api.PLANNED_WAIT_MS - 1)
        self.now += 1
        near.post(f"/offers/{near.sync()['offer']['id']}/decline")
        self.assertNotIn("offer", near.sync())
        offer = far.sync()["offer"]
        self.assertEqual(["DECLINED", "RINGING"], [q["state"] for q in self.mine()["queue"]])
        self.assertEqual("DECLINED", self.mine()["attempts"][0]["outcome"])
        far.post(f"/offers/{offer['id']}/decline")
        self.assertEqual("OPEN", self.mine()["status"])
        self.assertEqual(1, len(far.sync()["feed"]))
        late = Client(self, "VOLUNTEER", "Поздний", 43.0)
        late.sync()
        self.assertIn("offer", late.sync())

    def test_planned_accept_assigns_without_voice_call(self):
        vol, = self.volunteers(43.0)
        self.human.create("PLANNED")
        self.beat(vol, ms=api.PLANNED_WAIT_MS)
        status, body = vol.post(f"/offers/{vol.sync()['offer']['id']}/accept")
        self.assertEqual((200, "IN_PROGRESS", "NONE"), (status, body["status"], body["callState"]))
        self.assertNotIn("audioKey", body)
        self.assertEqual("В0", self.mine()["volunteerName"])

    def test_planned_soon_is_called_at_once(self):
        vol, = self.volunteers(43.0)
        self.human.create("PLANNED", scheduledAt=self.now + 3600_000)
        self.assertIn("offer", vol.sync())

    def test_planned_is_not_called_after_its_time(self):
        vol, = self.volunteers(43.0)
        self.human.create("PLANNED", scheduledAt=self.now + 1_000)
        self.assertIn("offer", vol.sync())
        self.beat(vol, ms=1_000)
        self.assertNotIn("offer", vol.sync())

    def test_taken_from_feed_or_cancelled_stops_ringing(self):
        near, far = self.volunteers(43.001, 43.02)
        for stop in ("take", "cancel"):
            self.now += 1
            req = self.human.create("PLANNED", scheduledAt=self.now + 3600_000)
            offer = near.sync()["offer"]
            (far if stop == "take" else self.human).post(f"/requests/{req['id']}/{stop}")
            self.assertNotIn("offer", near.sync())
            self.assertEqual(409, near.post(f"/offers/{offer['id']}/accept")[0])

    def test_released_request_goes_to_next_volunteer(self):
        near, far = self.volunteers(43.001, 43.02)
        req = self.human.create("PLANNED")
        near.post(f"/requests/{req['id']}/take")
        self.beat(near, far, ms=api.PLANNED_WAIT_MS)
        near.post(f"/requests/{req['id']}/release")
        self.assertIn("offer", far.sync())
        self.assertNotIn("offer", near.sync())

    def test_ranking_matches_android_formula(self):
        path = os.path.join(os.path.dirname(__file__), "../app/src/test/resources/eval/ranking_parity.csv")
        with open(path, encoding="utf-8") as f:
            rows = [line.strip().split(";") for line in f if line.strip() and not line.startswith("#")]
        self.assertGreaterEqual(len(rows), 5)
        for helped, same, metres, expected in rows:
            actual = ranking.score(int(helped), int(same), float(metres) if metres else None)
            self.assertAlmostEqual(float(expected), actual, places=6)

    def test_no_volunteers_then_publish_to_feed(self):
        self.assertEqual("UNANSWERED", self.human.create()["status"])
        req = self.mine()
        self.assertEqual("OPEN", self.human.post(f"/requests/{req['id']}/publish")[1]["status"])
        vol, = self.volunteers(43.0)
        self.assertEqual(req["id"], vol.sync()["feed"][0]["id"])

    def test_two_callers_never_ring_one_volunteer_together(self):
        vol, = self.volunteers(43.0)
        other = Client(self, "REQUESTER", "Борис")
        self.human.create()
        second = other.create()
        self.assertEqual("SEARCHING", second["status"])  # ждёт, а не получает отказ
        first_offer = vol.sync()["offer"]
        vol.post(f"/offers/{first_offer['id']}/decline")
        other.sync()
        self.assertEqual(second["id"], vol.sync()["offer"]["request"]["id"])

    def test_cancel_and_lost_caller_stop_ringing(self):
        vol, = self.volunteers(43.0)
        offer_id = None
        req = self.human.create()
        offer_id = vol.sync()["offer"]["id"]
        self.human.post(f"/requests/{req['id']}/cancel")
        self.assertNotIn("offer", vol.sync())
        self.assertEqual(409, vol.post(f"/offers/{offer_id}/accept")[0])
        self.human.create()
        vol.sync()
        self.now += api.REQUESTER_LOST_MS + 1
        self.assertNotIn("offer", vol.sync())
        self.assertEqual("CANCELLED", self.mine()["status"])

    def test_offline_volunteer_is_skipped(self):
        near, far = self.volunteers(43.001, 43.02)
        self.human.create()
        self.now += 5_000
        far.sync()
        self.now += 4_000  # ближайший пропал со связи
        far.sync(), self.human.sync()
        self.assertIn("offer", far.sync())
        self.assertEqual("UNREACHABLE", self.mine()["attempts"][0]["outcome"])

    def test_create_is_idempotent(self):
        request_id = str(uuid.uuid4())
        self.human.create("PLANNED", id=request_id)
        self.human.create("PLANNED", id=request_id)
        self.assertEqual(1, len(self.human.sync()["requests"]))

    def test_only_one_volunteer_takes_request(self):
        vols = self.volunteers(*[43.0] * 6)
        req = self.human.create("PLANNED")
        codes, barrier = [], threading.Barrier(len(vols))

        def take(v):
            barrier.wait()
            codes.append(v.post(f"/requests/{req['id']}/take")[0])

        threads = [threading.Thread(target=take, args=(v,)) for v in vols]
        [t.start() for t in threads], [t.join() for t in threads]
        self.assertEqual([200] + [409] * 5, sorted(codes))

    def test_private_data_is_hidden(self):
        vol, stranger = self.volunteers(43.0, 43.0)
        req = self.human.create("PLANNED")
        for item in vol.sync()["feed"]:
            self.assertFalse({"code", "requesterPhone", "requesterAddress", "requesterLat"} & item.keys())
            self.assertEqual("Анна", item["requesterName"])
        taken = vol.post(f"/requests/{req['id']}/take")[1]
        self.assertEqual("Абая 1", taken["requesterAddress"])
        self.assertNotIn("code", taken)
        self.assertNotIn("code", vol.sync()["requests"][0])
        self.assertNotIn("code", self.mine())  # работа ещё идёт
        self.assertEqual("AWAITING_CODE", vol.post(f"/requests/{req['id']}/finish")[1]["status"])
        self.assertRegex(self.mine()["code"], r"^\d{4}$")
        self.assertNotIn("code", vol.sync()["requests"][0])
        self.assertEqual(404, stranger.post(f"/requests/{req['id']}/confirm", code="0000")[0])
        self.assertEqual([], stranger.sync()["requests"])

    def test_code_counts_once_and_locks(self):
        vol, = self.volunteers(43.0)
        req = self.human.create("PLANNED", durationMin=90)
        path = f"/requests/{req['id']}/confirm"
        vol.post(f"/requests/{req['id']}/take")
        self.assertEqual(409, vol.post(path, code="0000")[0])  # сначала «Работа выполнена»
        vol.post(f"/requests/{req['id']}/finish")
        code = self.mine()["code"]
        wrong = "0000" if code != "0000" else "1111"
        self.assertEqual([400] * 4 + [429], [vol.post(path, code=wrong)[0] for _ in range(5)])
        self.assertEqual(429, vol.post(path, code=code)[0])
        self.now += api.CODE_LOCK_MS
        for _ in range(2):
            self.assertEqual("COMPLETED", vol.post(path, code=code)[1]["status"])
        self.assertEqual({"helped": 1, "minutes": 90, "points": 15}, vol.sync()["stats"])

    def test_release_returns_to_feed(self):
        vol, = self.volunteers(43.0)
        req = self.human.create("PLANNED")
        vol.post(f"/requests/{req['id']}/take")
        self.assertEqual(200, vol.post(f"/requests/{req['id']}/release")[0])
        self.assertEqual("OPEN", self.mine()["status"])
        self.assertEqual(1, len(vol.sync()["feed"]))

    def test_call_end_keeps_request_and_lost_peer_ends_call(self):
        vol, = self.volunteers(43.0)
        req = self.human.create()
        vol.post(f"/offers/{vol.sync()['offer']['id']}/accept")
        self.assertEqual("ACTIVE", self.mine()["callState"])
        self.now += api.CALL_LOST_MS + 1
        mine = self.mine()
        self.assertEqual(("ENDED", "IN_PROGRESS"), (mine["callState"], mine["status"]))
        self.assertNotIn("audioKey", mine)
        self.assertEqual(200, vol.post(f"/requests/{req['id']}/end-call")[0])

    def test_voice_without_ai_key_is_reported(self):
        with mock.patch.dict(os.environ):
            os.environ.pop("ANTHROPIC_API_KEY", None)
            self.assertEqual((503, {"error": "AI_UNAVAILABLE"}), self.human.post("/voice", phrase="аптека"))

    def test_voice_answer_is_validated(self):
        good = {"category": "PHARMACY", "when": "2026-12-17T15:00", "description": "Лекарство", "urgent": False}
        self.assertEqual(good, voice_ai.validate(good))
        self.assertIsNone(voice_ai.validate({**good, "category": "HACK"})["category"])
        self.assertIsNone(voice_ai.validate({**good, "when": "завтра"})["when"])

    def test_auth_and_roles(self):
        self.human.headers = {}
        self.assertEqual(401, self.human.post("/sync")[0])
        vol, = self.volunteers(43.0)
        self.assertEqual(403, vol.post("/requests")[0])


class RelayTest(unittest.TestCase):
    def test_forwards_between_two_sides_only(self):
        relay = api.AudioRelay()
        relay.start(0, "127.0.0.1")
        relay.open("room", "a", "b")
        a, b, thief = (socket.socket(socket.AF_INET, socket.SOCK_DGRAM) for _ in range(3))
        target = ("127.0.0.1", relay.port)
        key_a, key_b = (bytes.fromhex(relay.key_for("room", u)) for u in "ab")
        for s in (a, b, thief):
            s.settimeout(1)
        b.sendto(key_b + b"\0", target)
        a.sendto(key_a + b"hello", target)
        self.assertEqual(b"hello", b.recv(100))
        b.sendto(key_b + b"hi", target)
        self.assertEqual(b"hi", a.recv(100))
        thief.sendto(b"x" * 16 + b"noise", target)
        relay.close("room")
        a.sendto(key_a + b"late", target)
        b.settimeout(0.3)
        with self.assertRaises(TimeoutError):
            b.recv(100)
        [s.close() for s in (a, b, thief)]


if __name__ == "__main__":
    unittest.main()
