#!/system/bin/sh
MODDIR=${0%/*}
data=/data/adb/credguard
pid=$(cat "$data/credguard.pid" 2>/dev/null)
case "$pid" in ''|*[!0-9]*|0|1) pid='' ;; esac
if [ -n "$pid" ] && [ "$(readlink "/proc/$pid/exe")" = "$MODDIR/bin/credguard" ] && kill -0 "$pid" 2>/dev/null; then
  printf 'CredGuard PID %s\n' "$pid"
  awk -v pid="$pid" '$1==pid {print "Hooks:", $2, " Mode:", $3}' "$data/runtime" 2>/dev/null
else
  echo 'CredGuard stopped | Hooks: 0 | Mode: —'
fi
printf 'SELinux: %s\n' "$(getenforce 2>/dev/null || echo unknown)"
tail -n 1000 "$data/events.jsonl" 2>/dev/null | awk '/"severity":"critical"/ && !/"suppressed":true/{n++} END{print "Critical (last 1000, unsuppressed):", n+0}'
if /system/bin/cmd package path com.credguard.app 2>/dev/null | grep -q '^package:'; then
  /system/bin/am start -n com.credguard.app/.MainActivity
else
  "$MODDIR/bin/credguard" --test-notify
fi
