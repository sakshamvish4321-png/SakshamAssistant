#!/data/data/com.termux/files/usr/bin/bash
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"

if [ -f "$DIR/.env" ]; then
  set -a
  source "$DIR/.env"
  set +a
fi

exec "$DIR/.venv/bin/uvicorn" server:app --host 0.0.0.0 --port "${CAILIN_PORT:-8080}"
