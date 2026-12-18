package com.credguard.app.data

import android.util.Base64
import org.json.JSONObject

object CredGuardRepository {
    private const val DATA_DIR = "/data/adb/credguard"
    private const val MOD_DIR = "/data/adb/modules/credguard"
    private const val BIN = "$MOD_DIR/bin/credguard"
    private const val CONFIG_TOML = "$DATA_DIR/config.toml"
    private const val EVENTS_LOG = "$DATA_DIR/events.jsonl"
    private const val DAEMON_LOG = "$DATA_DIR/daemon.log"
    private const val BASELINE_JSON = "$DATA_DIR/baseline.json"
    private const val PID_FILE = "$DATA_DIR/credguard.pid"
    private const val HARDENING_FLAG = "$DATA_DIR/enable_hardening"

    private val CGROUP_PROCS = listOf(
        "/sys/fs/cgroup/cgroup.procs",
        "/dev/memcg/cgroup.procs",
        "/dev/cpuset/cgroup.procs",
        "/dev/cpuctl/cgroup.procs",
        "/dev/blkio/cgroup.procs",
        "/dev/freezer/cgroup.procs",
    )

    suspend fun fetchStatus(): DaemonStatus {
        val script = """
            mod=0
            ver=""
            if [ -d "$MOD_DIR" ]; then
              mod=1
              ver=$(awk -F= '/^version=/{print ${'$'}2; exit}' "$MOD_DIR/module.prop" 2>/dev/null || true)
            fi
            pid=$(cat "$PID_FILE" 2>/dev/null || true)
            running=0
            rss=""
            oom=""
            cg=""
            if [ -n "${'$'}pid" ] && [ "$(cat "/proc/${'$'}pid/comm" 2>/dev/null || true)" = "credguard" ] && kill -0 "${'$'}pid" 2>/dev/null; then
              running=1
              rss=$(awk '/^VmRSS:/{print ${'$'}2; exit}' "/proc/${'$'}pid/status" 2>/dev/null || true)
              oom=$(cat "/proc/${'$'}pid/oom_score_adj" 2>/dev/null || true)
              cg=$(awk -F: '${'$'}1=="0"{print ${'$'}3; exit}' "/proc/${'$'}pid/cgroup" 2>/dev/null || true)
            fi
            enf=$(getenforce 2>/dev/null || echo Unknown)
            bpffs=0; [ -d /sys/fs/bpf ] && bpffs=1
            tracefs=0; { [ -d /sys/kernel/tracing ] || [ -d /sys/kernel/debug/tracing ]; } && tracefs=1
            btf=0; [ -e /sys/kernel/btf/vmlinux ] && btf=1
            hard=0; [ -f "$HARDENING_FLAG" ] && hard=1
            total=$(wc -l < "$EVENTS_LOG" 2>/dev/null || echo 0)
            crit=$(awk '/"severity":"critical"/{c++} END{print c+0}' "$EVENTS_LOG" 2>/dev/null || echo 0)
            base=$(awk '/": "/ && !/"boot_id"/{c++} END{print c+0}' "$BASELINE_JSON" 2>/dev/null || echo 0)
            probes=$(awk '/Loading eBPF object/{c=0} /Attached /{c++} END{print c+0}' "$DAEMON_LOG" 2>/dev/null || echo 0)
            app_pkg="com.credguard.app"
            if [ -f "$CONFIG_TOML" ] && grep -q '^notify_app_package[[:space:]]*=' "$CONFIG_TOML" 2>/dev/null; then
              cfg_pkg=$(awk -F'"' '/^notify_app_package[[:space:]]*=/{print ${'$'}2; exit}' "$CONFIG_TOML" 2>/dev/null || true)
              [ -n "${'$'}cfg_pkg" ] && app_pkg="${'$'}cfg_pkg"
            fi
            wl=$(/system/bin/cmd deviceidle whitelist 2>/dev/null | awk -F, -v pkg="${'$'}app_pkg" '${'$'}2==pkg{f=1} END{print f+0}')
            printf 'mod=%s\nver=%s\nrunning=%s\npid=%s\nrss=%s\noom=%s\ncg=%s\nenf=%s\nbpffs=%s\ntracefs=%s\nbtf=%s\nhard=%s\ntotal=%s\ncrit=%s\nbase=%s\nprobes=%s\nwl=%s\n' \
              "${'$'}mod" "${'$'}ver" "${'$'}running" "${'$'}pid" "${'$'}rss" "${'$'}oom" "${'$'}cg" "${'$'}enf" "${'$'}bpffs" "${'$'}tracefs" "${'$'}btf" "${'$'}hard" "${'$'}total" "${'$'}crit" "${'$'}base" "${'$'}probes" "${'$'}wl"
        """.trimIndent()

        val res = RootShell.exec(script, timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "读取状态失败 (${res.exitCode})" })
        }

        val map = buildMap {
            for (line in res.stdout.lines()) {
                val idx = line.indexOf('=')
                if (idx > 0) {
                    put(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
                }
            }
        }

        fun optInt(key: String): Int? = map[key]?.takeIf { it.isNotEmpty() }?.toIntOrNull()

        return DaemonStatus(
            running = map["running"] == "1",
            pid = optInt("pid"),
            rssKb = optInt("rss"),
            oomScoreAdj = optInt("oom"),
            cgroupV2 = map["cg"]?.takeIf { it.isNotEmpty() },
            selinuxMode = map["enf"].orEmpty().ifEmpty { "Unknown" },
            bpffs = map["bpffs"] == "1",
            tracefs = map["tracefs"] == "1",
            btf = map["btf"] == "1",
            hardeningEnabled = map["hard"] == "1",
            baselineCount = optInt("base") ?: 0,
            totalEvents = optInt("total") ?: 0,
            criticalEvents = optInt("crit") ?: 0,
            attachedProbes = optInt("probes") ?: 0,
            moduleInstalled = map["mod"] == "1",
            moduleVersion = map["ver"]?.takeIf { it.isNotEmpty() },
            batteryWhitelisted = map["wl"] == "1",
        )
    }

    suspend fun fetchConfig(): CredGuardConfig {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --dump-config-json", timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "读取配置失败 (${res.exitCode})" } })
        }
        val start = res.stdout.indexOf('{')
        val end = res.stdout.lastIndexOf('}')
        if (start < 0 || end <= start) {
            error("配置输出不是合法 JSON")
        }
        return CredGuardConfig.fromJson(JSONObject(res.stdout.substring(start, end + 1)))
    }

    suspend fun saveConfigAndReload(cfg: CredGuardConfig) {
        val b64 = Base64.encodeToString(cfg.toJson().toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val tmpJson = "$DATA_DIR/config.new.json"
        val script = """
            set -e
            mkdir -p "$DATA_DIR"
            printf '%s' '$b64' | base64 -d > "$tmpJson"
            "$BIN" --config "$CONFIG_TOML" --write-config-json "$tmpJson"
            rm -f "$tmpJson"
            sh "$MOD_DIR/service.sh" </dev/null >/dev/null 2>&1
            sleep 1
        """.trimIndent()

        val res = RootShell.exec(script, timeoutMs = 10_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "保存并重载失败 (${res.exitCode})" } })
        }
    }

    suspend fun startOrRestartDaemon() {
        val res = RootShell.exec(
            "sh \"$MOD_DIR/service.sh\" </dev/null >/dev/null 2>&1 && sleep 1",
            timeoutMs = 8_000L,
        )
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "启动/重启守护进程失败 (${res.exitCode})" } })
        }
    }

    suspend fun stopDaemon() {
        val moveProcs = CGROUP_PROCS.joinToString(" ")
        val script = """
            move_root() {
              for cg in $moveProcs; do
                if [ -w "${'$'}cg" ]; then
                  echo "${'$'}1" > "${'$'}cg" 2>/dev/null || true
                fi
              done
            }
            pids=""
            if [ -f "$PID_FILE" ]; then
              old=$(cat "$PID_FILE" 2>/dev/null || true)
              [ -n "${'$'}old" ] && pids="${'$'}old"
              rm -f "$PID_FILE"
            fi
            for p in $(pidof credguard 2>/dev/null || true); do
              case " ${'$'}pids " in
                *" ${'$'}p "*) ;;
                *) pids="${'$'}pids ${'$'}p" ;;
              esac
            done
            signaled=""
            for p in ${'$'}pids; do
              [ -n "${'$'}p" ] || continue
              if [ "$(cat "/proc/${'$'}p/comm" 2>/dev/null || true)" = "credguard" ] && kill -0 "${'$'}p" 2>/dev/null; then
                move_root "${'$'}p"
                kill "${'$'}p" 2>/dev/null || true
                signaled="${'$'}signaled ${'$'}p"
              fi
            done
            if [ -n "${'$'}signaled" ]; then
              sleep 1
              for p in ${'$'}signaled; do
                if kill -0 "${'$'}p" 2>/dev/null; then
                  move_root "${'$'}p"
                  kill -9 "${'$'}p" 2>/dev/null || true
                fi
              done
            fi
        """.trimIndent()

        val res = RootShell.exec(script, timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "停止守护进程失败 (${res.exitCode})" })
        }
    }

    suspend fun sendTestNotification(): String {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --test-notify", timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "测试通知发送失败 (${res.exitCode})" } })
        }
        return res.stdout.trim().ifEmpty { "测试通知已发送" }
    }

    suspend fun resetBaseline() {
        val script = """
            "$BIN" --log "$EVENTS_LOG" --reset-baseline && \
            sh "$MOD_DIR/service.sh" </dev/null >/dev/null 2>&1 && \
            sleep 1
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 8_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "重建基线失败 (${res.exitCode})" })
        }
    }

    suspend fun optimizeWakeWhitelist(appPackage: String = "com.credguard.app") {
        val safePkg = appPackage.trim()
            .takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '_' } }
            ?: "com.credguard.app"
        val script = """
            /system/bin/cmd deviceidle whitelist +"$safePkg" >/dev/null 2>&1 || true
            /system/bin/cmd appops set --user 0 "$safePkg" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
            /system/bin/cmd appops set --user 0 "$safePkg" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
            /system/bin/cmd activity set-standby-bucket --user 0 "$safePkg" active >/dev/null 2>&1 || true
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 5_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "后台唤醒白名单设置失败 (${res.exitCode})" })
        }
    }

    suspend fun toggleHardening(enable: Boolean) {
        val script = if (enable) {
            """
            mkdir -p "$DATA_DIR"
            touch "$HARDENING_FLAG"
            [ -w /proc/sys/kernel/io_uring_disabled ] && echo 2 > /proc/sys/kernel/io_uring_disabled || true
            [ -w /proc/sys/vm/unprivileged_userfaultfd ] && echo 0 > /proc/sys/vm/unprivileged_userfaultfd || true
            [ -w /proc/sys/kernel/perf_event_paranoid ] && echo 3 > /proc/sys/kernel/perf_event_paranoid || true
            """.trimIndent()
        } else {
            "rm -f \"$HARDENING_FLAG\""
        }
        val res = RootShell.exec(script, timeoutMs = 5_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "切换攻击面收敛失败 (${res.exitCode})" })
        }
    }

    suspend fun fetchEvents(limit: Int = 200): List<EventRecord> {
        val res = RootShell.exec(
            "[ -f \"$EVENTS_LOG\" ] && tail -n $limit \"$EVENTS_LOG\" || true",
            timeoutMs = 6_000L,
        )
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "读取事件日志失败 (${res.exitCode})" })
        }
        return res.stdout
            .lineSequence()
            .mapNotNull(EventRecord::fromJson)
            .toList()
            .asReversed()
    }

    suspend fun fetchDaemonLog(lines: Int = 120): String {
        val res = RootShell.exec(
            "[ -f \"$DAEMON_LOG\" ] && tail -n $lines \"$DAEMON_LOG\" || echo 'daemon.log 暂无内容'",
            timeoutMs = 6_000L,
        )
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "读取守护进程日志失败 (${res.exitCode})" })
        }
        return res.stdout.trim()
    }

    suspend fun clearEvents() {
        val res = RootShell.exec(": > \"$EVENTS_LOG\" && rm -f \"${EVENTS_LOG}.1\"", timeoutMs = 5_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "清空事件日志失败 (${res.exitCode})" })
        }
    }
}
