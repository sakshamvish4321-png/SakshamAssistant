#!/data/data/com.termux/files/usr/bin/bash
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
"$DIR/start.sh" &
SERVER_PID=$!
trap "kill $SERVER_PID 2>/dev/null || true" EXIT
sleep 2
exec cloudflared tunnel --no-autoupdate --url "http://127.0.0.1:${CAILIN_PORT:-8080}"
