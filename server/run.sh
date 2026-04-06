#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export PYTHONPATH="$PWD:${PYTHONPATH:-}"
PORT="${PORT:-8083}"
exec python3 -m uvicorn app:app --host 0.0.0.0 --port "$PORT"
