"""Доступ к базе: PostgreSQL, если он доступен, иначе локальный файл SQLite.

- Заданы переменные PG_* — работаем только с PostgreSQL (ошибка подключения не скрывается).
- Не заданы — пробуем PostgreSQL с настройками по умолчанию, при неудаче берём SQLite.
Таблицы создаются при запуске, существующие данные не трогаем.
"""
import os
import sqlite3
from contextlib import contextmanager

import psycopg2
from psycopg2.extras import RealDictCursor

PG_CONFIG = {
    "host": os.environ.get("PG_HOST", "localhost"),
    "port": int(os.environ.get("PG_PORT", "5432")),
    "dbname": os.environ.get("PG_DB", "janynda"),
    "user": os.environ.get("PG_USER", "postgres"),
    "password": os.environ.get("PG_PASSWORD", "postgres"),
    "connect_timeout": 3,
}
PG_REQUIRED = any(
    name in os.environ for name in ("PG_HOST", "PG_PORT", "PG_DB", "PG_USER", "PG_PASSWORD")
)
SQLITE_PATH = os.environ.get(
    "SQLITE_PATH", os.path.join(os.path.dirname(os.path.abspath(__file__)), "ryadom.db")
)
# В SQLite нет типа boolean: без преобразования приложение получило бы 0/1 вместо true/false.
BOOL_COLUMNS = {"is_online", "is_confirmed", "location_test"}

SCHEMA = [
    """
    CREATE TABLE IF NOT EXISTS volunteers (
        id {pk},
        name TEXT NOT NULL,
        district TEXT NOT NULL DEFAULT 'Центр',
        route_note TEXT NOT NULL DEFAULT '',
        is_online BOOLEAN NOT NULL DEFAULT TRUE,
        helped_count INTEGER NOT NULL DEFAULT 0,
        last_event TEXT NOT NULL DEFAULT ''
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS help_calls (
        id {pk},
        requester_name TEXT NOT NULL,
        help_type TEXT NOT NULL,
        district TEXT NOT NULL,
        scheduled_for TEXT NOT NULL,
        notes TEXT NOT NULL DEFAULT '',
        status TEXT NOT NULL DEFAULT 'OPEN',
        confirm_code TEXT NOT NULL,
        help_chance INTEGER NOT NULL DEFAULT 0,
        volunteer_id INTEGER REFERENCES volunteers(id),
        is_confirmed BOOLEAN NOT NULL DEFAULT FALSE
    )
    """,
    # Заявки и каскад (requests_api.py). Время — миллисекунды с 1970 года.
    """
    CREATE TABLE IF NOT EXISTS v2_users (
        id TEXT PRIMARY KEY,
        token TEXT NOT NULL UNIQUE,
        role TEXT NOT NULL,
        profile TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS v2_requests (
        id TEXT PRIMARY KEY,
        type TEXT NOT NULL,
        category TEXT NOT NULL,
        description TEXT NOT NULL,
        scheduled_at BIGINT NOT NULL,
        duration_min INTEGER NOT NULL,
        status TEXT NOT NULL,
        call_state TEXT NOT NULL,
        requester_id TEXT NOT NULL REFERENCES v2_users(id),
        volunteer_id TEXT REFERENCES v2_users(id),
        room_id TEXT NOT NULL,
        code TEXT NOT NULL,
        code_errors INTEGER NOT NULL DEFAULT 0,
        code_locked_until BIGINT NOT NULL DEFAULT 0,
        lat DOUBLE PRECISION NOT NULL,
        lon DOUBLE PRECISION NOT NULL,
        location_test BOOLEAN NOT NULL,
        created_at BIGINT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS v2_offers (
        id TEXT PRIMARY KEY,
        request_id TEXT NOT NULL REFERENCES v2_requests(id),
        volunteer_id TEXT NOT NULL REFERENCES v2_users(id),
        outcome TEXT NOT NULL,
        distance_m DOUBLE PRECISION NOT NULL,
        created_at BIGINT NOT NULL,
        expires_at BIGINT NOT NULL
    )
    """,
]

_backend = None


class _SqliteCursor:
    """Тот же интерфейс, что у курсора psycopg2: параметры %s, строки — словари."""

    def __init__(self, cursor):
        self._cursor = cursor

    def execute(self, sql, params=()):
        self._cursor.execute(sql.replace("%s", "?"), params)

    def _to_dict(self, row):
        if row is None:
            return None
        return {k: bool(row[k]) if k in BOOL_COLUMNS else row[k] for k in row.keys()}

    def fetchone(self):
        return self._to_dict(self._cursor.fetchone())

    def fetchall(self):
        return [self._to_dict(r) for r in self._cursor.fetchall()]


def init_db():
    """Выбирает базу и создаёт таблицы. Возвращает название базы для вывода в консоль."""
    global _backend
    try:
        psycopg2.connect(**PG_CONFIG).close()
        _backend = "postgres"
    except psycopg2.OperationalError:
        if PG_REQUIRED:
            raise
        _backend = "sqlite"

    pk = "SERIAL PRIMARY KEY" if _backend == "postgres" else "INTEGER PRIMARY KEY AUTOINCREMENT"
    with db_cursor() as cur:
        for statement in SCHEMA:
            cur.execute(statement.format(pk=pk))
    if _backend == "postgres":
        return f"PostgreSQL ({PG_CONFIG['dbname']})"
    return f"SQLite ({SQLITE_PATH})"


@contextmanager
def db_cursor():
    """Одна транзакция: commit при успехе, rollback при ошибке, соединение всегда закрывается."""
    if _backend == "postgres":
        conn = psycopg2.connect(**PG_CONFIG, cursor_factory=RealDictCursor)
        cur = conn.cursor()
    else:
        conn = sqlite3.connect(SQLITE_PATH, timeout=10)
        conn.row_factory = sqlite3.Row
        cur = _SqliteCursor(conn.cursor())
    try:
        yield cur
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
