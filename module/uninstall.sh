#!/system/bin/sh
DATA_DIR="/data/adb/credguard"
PID_FILE="$DATA_DIR/credguard.pid"

if [ -f "$PID_FILE" ]; then
  pid=$(cat "$PID_FILE" 2>/dev/null || true)
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    kill "$pid" 2>/dev/null || true
    sleep 1
    kill -9 "$pid" 2>/dev/null || true
  fi
fi

rm -rf "$DATA_DIR"
