#!/bin/sh
# Запуск сервера одной командой (macOS / Linux). Windows — см. docs/SETUP.md.
set -e
cd "$(dirname "$0")"
[ -d .venv ] || python3 -m venv .venv
.venv/bin/python -m pip install -q --disable-pip-version-check -r requirements.txt
exec .venv/bin/python app.py
