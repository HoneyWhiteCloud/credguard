#!/system/bin/sh
MODDIR=${0%/*}
umask 0077

move_to_root_cgroup() {
  pid="$1"
  [ -n "$pid" ] || return 0
  for cg in \
    /sys/fs/cgroup/cgroup.procs \
    /dev/memcg/cgroup.procs \
    /dev/cpuset/cgroup.procs \
    /dev/cpuctl/cgroup.procs \
    /dev/blkio/cgroup.procs \
    /dev/freezer/cgroup.procs; do
    if [ -w "$cg" ]; then
      echo "$pid" > "$cg" 2>/dev/null || true
    fi
  done
}

# 从 WebUI/App 宿主 cgroup 脱离，避免切后台后被 Android freezer 冻结
move_to_root_cgroup "$$"

DATA_DIR="/data/adb/credguard"
PID_FILE="$DATA_DIR/credguard.pid"
DAEMON_LOG="$DATA_DIR/daemon.log"
EVENTS_LOG="$DATA_DIR/events.jsonl"
CONFIG_FILE="$DATA_DIR/config.toml"
BIN="$MODDIR/bin/credguard"
BPF_OBJ="$MODDIR/bin/credguard.bpf.o"

# 等待系统开机完成（最多 60 秒）
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 60 ]; do
  sleep 1
  i=$((i + 1))
done

mkdir -p "$DATA_DIR"
chmod 700 "$DATA_DIR"
chmod 600 "$CONFIG_FILE" "$DAEMON_LOG" "$EVENTS_LOG" "$PID_FILE" 2>/dev/null || true

# 清理可能残留（或被 freezer 冻结）的旧进程
stale_pids=""
if [ -f "$PID_FILE" ]; then
  old_pid=$(cat "$PID_FILE" 2>/dev/null || true)
  [ -n "$old_pid" ] && stale_pids="$old_pid"
  rm -f "$PID_FILE"
fi
for p in $(pidof credguard 2>/dev/null || true); do
  case " $stale_pids " in
    *" $p "*) ;;
    *) stale_pids="$stale_pids $p" ;;
  esac
done

signaled_pids=""
for p in $stale_pids; do
  [ -n "$p" ] && [ "$p" != "$$" ] || continue
  if [ "$(cat "/proc/$p/comm" 2>/dev/null || true)" = "credguard" ] && kill -0 "$p" 2>/dev/null; then
    move_to_root_cgroup "$p"
    kill "$p" 2>/dev/null || true
    signaled_pids="$signaled_pids $p"
  fi
done

if [ -n "$signaled_pids" ]; then
  sleep 1
  for p in $signaled_pids; do
    if kill -0 "$p" 2>/dev/null; then
      move_to_root_cgroup "$p"
      kill -9 "$p" 2>/dev/null || true
    fi
  done
fi

# 可选攻击面收敛：创建 /data/adb/credguard/enable_hardening 空文件即可开启
apply_sysctl() {
  path="$1"
  val="$2"
  if [ -w "$path" ]; then
    echo "$val" > "$path" 2>/dev/null || true
  fi
}

if [ -f "$DATA_DIR/enable_hardening" ]; then
  apply_sysctl /proc/sys/kernel/io_uring_disabled 2
  apply_sysctl /proc/sys/vm/unprivileged_userfaultfd 0
  apply_sysctl /proc/sys/kernel/perf_event_paranoid 3
fi

if [ ! -x "$BIN" ]; then
  echo "[credguard] missing executable: $BIN" >>"$DAEMON_LOG"
  exit 0
fi

if [ ! -f "$BPF_OBJ" ]; then
  echo "[credguard] missing eBPF object: $BPF_OBJ" >>"$DAEMON_LOG"
  exit 0
fi

if [ ! -f "$CONFIG_FILE" ] && [ -f "$MODDIR/config.toml" ]; then
  cp "$MODDIR/config.toml" "$CONFIG_FILE"
fi

nohup "$BIN" \
  --config "$CONFIG_FILE" \
  --bpf "$BPF_OBJ" \
  --log "$EVENTS_LOG" \
  </dev/null >>"$DAEMON_LOG" 2>&1 &
child_pid=$!
echo "$child_pid" > "$PID_FILE"
echo -999 > "/proc/$child_pid/oom_score_adj" 2>/dev/null || true
move_to_root_cgroup "$child_pid"

# 豁免控制端 App 的 Doze / 后台限制，确保高危告警广播零延迟唤醒
if [ -f "$CONFIG_FILE" ] && grep -q '^notify_app_package[[:space:]]*=' "$CONFIG_FILE" 2>/dev/null; then
  app_pkg=$(awk -F'"' '/^notify_app_package[[:space:]]*=/{print $2; exit}' "$CONFIG_FILE" 2>/dev/null || true)
else
  app_pkg="com.credguard.app"
fi
if [ -n "$app_pkg" ] && /system/bin/cmd package list packages -e "$app_pkg" 2>/dev/null | grep -qx "package:$app_pkg"; then
  /system/bin/cmd deviceidle whitelist +"$app_pkg" >/dev/null 2>&1 || true
  /system/bin/cmd appops set --user 0 "$app_pkg" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
  /system/bin/cmd appops set --user 0 "$app_pkg" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
  /system/bin/cmd activity set-standby-bucket --user 0 "$app_pkg" active >/dev/null 2>&1 || true
fi
