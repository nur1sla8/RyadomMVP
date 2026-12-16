"""Пересылка голоса между двумя участниками звонка по UDP.

Пакет от телефона: 16 байт личного ключа + звук. Сервер по ключу узнаёт звонок и сторону,
запоминает адрес отправителя и пересылает звук второй стороне уже без ключа.
Телефонам не нужно видеть друг друга: достаточно, чтобы оба видели сервер (работает и из эмулятора).
Содержимое не сохраняется и не шифруется.
"""
import secrets
import socket
import threading

KEY_BYTES = 16
MAX_PACKET = 4096


class AudioRelay:
    def __init__(self):
        self.port = None
        self._lock = threading.Lock()
        self._rooms = {}  # room_id -> {user_id: key}
        self._peers = {}  # key -> {"other": key второй стороны, "addr": последний адрес}
        self._sock = None

    def start(self, port, host="0.0.0.0"):
        self._sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self._sock.bind((host, port))
        self.port = self._sock.getsockname()[1]
        threading.Thread(target=self._loop, name="audio-relay", daemon=True).start()

    def open(self, room_id, user_a, user_b):
        key_a, key_b = secrets.token_bytes(KEY_BYTES), secrets.token_bytes(KEY_BYTES)
        with self._lock:
            self._rooms[room_id] = {user_a: key_a, user_b: key_b}
            self._peers[key_a] = {"other": key_b, "addr": None}
            self._peers[key_b] = {"other": key_a, "addr": None}

    def key_for(self, room_id, user_id):
        """Ключ участника в hex или None, если звонок закрыт."""
        with self._lock:
            key = self._rooms.get(room_id, {}).get(user_id)
        return key.hex() if key else None

    def close(self, room_id):
        with self._lock:
            for key in self._rooms.pop(room_id, {}).values():
                self._peers.pop(key, None)

    def _loop(self):
        while True:
            try:
                data, addr = self._sock.recvfrom(MAX_PACKET)
            except OSError:
                # Windows сообщает так об отключившемся собеседнике; закрытый сокет — выход.
                if self._sock.fileno() == -1:
                    return
                continue
            if len(data) <= KEY_BYTES:
                continue
            with self._lock:
                me = self._peers.get(data[:KEY_BYTES])
                if me is None:
                    continue
                me["addr"] = addr
                target = self._peers[me["other"]]["addr"]
            if target:
                try:
                    self._sock.sendto(data[KEY_BYTES:], target)
                except OSError:
                    pass
