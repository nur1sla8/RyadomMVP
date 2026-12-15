import os
import random
import string
import numpy as np
import psycopg2
from psycopg2.extras import RealDictCursor
from flask import Flask, jsonify, request
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import accuracy_score, roc_auc_score
from sklearn.model_selection import train_test_split

app = Flask(__name__)

DB_CONFIG = {
    "host": os.environ.get("PG_HOST", "localhost"),
    "port": int(os.environ.get("PG_PORT", "5432")),
    "dbname": os.environ.get("PG_DB", "janynda"),
    "user": os.environ.get("PG_USER", "postgres"),
    "password": os.environ.get("PG_PASSWORD", "postgres"),
}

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


def get_conn():
    return psycopg2.connect(**DB_CONFIG, cursor_factory=RealDictCursor)


def build_features(volunteer, call_district, help_type, scheduled_for):
    same_district = 1.0 if (
        (volunteer.get("district") or "").strip().lower() == (call_district or "").strip().lower()
    ) else 0.0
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
    if (volunteer.get("district") or "").strip().lower() == (call_district or "").strip().lower():
        reasons.append(f"совпадает район ({volunteer.get('district')})")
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
    with get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT 1 AS ok")
            cur.fetchone()
    return jsonify({"status": "ok", "ml_metrics": METRICS})


@app.get("/volunteers")
def list_volunteers():
    with get_conn() as conn:
        with conn.cursor() as cur:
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

    with get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO volunteers (name, district, route_note, is_online, helped_count, last_event)
                VALUES (%s, %s, %s, TRUE, 0, 'Аккаунт создан')
                RETURNING *
                """,
                (name, district, route_note),
            )
            row = cur.fetchone()
            conn.commit()
    return jsonify(row), 201


@app.post("/volunteers/<int:vol_id>/status")
def update_volunteer_status(vol_id):
    data = request.get_json(force=True) or {}
    is_online = bool(data.get("is_online", True))
    last_event = (data.get("last_event") or ("На линии" if is_online else "Не в сети")).strip()

    with get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute(
                """
                UPDATE volunteers
                SET is_online = %s, last_event = %s
                WHERE id = %s
                RETURNING *
                """,
                (is_online, last_event, vol_id),
            )
            row = cur.fetchone()
            if not row:
                return jsonify({"error": "volunteer not found"}), 404
            conn.commit()
    return jsonify(row)


@app.post("/calls")
def create_call():
    data = request.get_json(force=True) or {}
    requester_name = (data.get("requester_name") or "Гость").strip()
    help_type = (data.get("help_type") or "accompaniment").strip()
    district = (data.get("district") or "Центр").strip()
    scheduled_for = (data.get("scheduled_for") or "Сейчас").strip()
    notes = (data.get("notes") or "").strip()

    with get_conn() as conn:
        with conn.cursor() as cur:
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
            conn.commit()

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

    with get_conn() as conn:
        with conn.cursor() as cur:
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
            conn.commit()
    return jsonify(call_row)


@app.post("/calls/<int:call_id>/confirm")
def confirm_call_by_pin(call_id):
    data = request.get_json(force=True) or {}
    code = (data.get("confirm_code") or "").strip()
    if not code:
        return jsonify({"error": "confirm_code is required"}), 400

    with get_conn() as conn:
        with conn.cursor() as cur:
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
            conn.commit()

    return jsonify({
        "confirmed": True,
        "call": updated_call,
        "volunteer": updated_vol,
    })


if __name__ == "__main__":
    train_ranker()
    print("ML ranker metrics:", METRICS)
    app.run(host="0.0.0.0", port=8080, debug=True)