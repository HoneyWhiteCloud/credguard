package com.credguard.app.data

import android.content.Context
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object CredGuardRepository {
    private const val DATA_DIR = "/data/adb/credguard"
    private const val MOD_DIR = "/data/adb/modules/credguard"
    private const val BIN = "$MOD_DIR/bin/credguard"
    private const val CONFIG_TOML = "$DATA_DIR/config.toml"
    private const val EVENTS_LOG = "$DATA_DIR/events.jsonl"
    private const val EVENTS_LOG_BACKUP = "$DATA_DIR/events.jsonl.1"
    private const val DAEMON_LOG = "$DATA_DIR/daemon.log"
    private const val BASELINE_JSON = "$DATA_DIR/baseline.json"
    private const val PID_FILE = "$DATA_DIR/credguard.pid"
    private const val HARDENING_FLAG = "$DATA_DIR/enable_hardening"

    // Keep indentation intact when embedding this in scripts that also use here-documents.
    private val daemonLookup = """
            pid=$(cat "$PID_FILE" 2>/dev/null || true)
            running=0
            is_daemon() {
              case "$1" in ""|*[!0-9]*|0|1) return 1 ;; esac
              case "$(readlink "/proc/$1/exe" 2>/dev/null)" in
                "$BIN"|"$BIN (deleted)") ;;
                *) return 1 ;;
              esac
              if tr '\000' '\n' < "/proc/$1/cmdline" 2>/dev/null | grep -Eq '^--(.*json|test-notify|reset-baseline|check-env|lock-events-fd9)$'; then
                return 1
              fi
              kill -0 "$1" 2>/dev/null
            }
            if is_daemon "${'$'}pid"; then
              running=1
            else
              pid=""
              for cand in $(pidof credguard 2>/dev/null || true); do
                if is_daemon "${'$'}cand"; then
                  pid="${'$'}cand"
                  running=1
                  break
                fi
              done
            fi
    """

    suspend fun fetchStatus(): DaemonStatus {
        val script = """
            mod=0
            ver=""
            if [ -d "$MOD_DIR" ]; then
              mod=1
              ver=$(awk -F= '/^version=/{print ${'$'}2; exit}' "$MOD_DIR/module.prop" 2>/dev/null || true)
            fi
            $daemonLookup
            rss=""
            oom=""
            cg=""
            if [ "${'$'}running" = "1" ]; then
              rss=$(awk '/^VmRSS:/{print ${'$'}2; exit}' "/proc/${'$'}pid/status" 2>/dev/null || true)
              oom=$(cat "/proc/${'$'}pid/oom_score_adj" 2>/dev/null || true)
              cg=$(awk -F: '${'$'}1=="0"{print ${'$'}3; exit}' "/proc/${'$'}pid/cgroup" 2>/dev/null || true)
            fi
            getprop | awk -F'\\]: \\[' -v keys=" ${OemCompatibilityManager.keys.joinToString(" ")} " '
              {key=substr(${'$'}1,2); if(index(keys," "key" ")) print key"="substr(${'$'}2,1,length(${'$'}2)-1)}'
            if [ "$(getprop ro.product.manufacturer | tr '[:upper:]' '[:lower:]')" = samsung ]; then
              for feature in knox rkp uh; do
                if [ -d "/sys/module/${'$'}feature" ] || grep -Eqi "[[:space:]]${'$'}{feature}_" /proc/kallsyms 2>/dev/null; then
                  echo "feature_${'$'}feature=1"
                fi
              done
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
            if [ "${'$'}running" = 1 ]; then
              awk -v p="${'$'}pid" '${'$'}1==p{
                print "mode=" ${'$'}3
                print "hooks=" ${'$'}2
                if (length(${'$'}4) > 0) print "runtime_key=1"
              }' "$DATA_DIR/runtime" 2>/dev/null
            fi
            if [ -x "$BIN" ]; then
              printf 'profile=%s\n' "$("$BIN" --env-info-json 2>/dev/null)"
            fi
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
            error(res.stderr.ifBlank { "Status check failed (${res.exitCode})" })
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
            oem = OemCompatibilityManager.detect(Build.MANUFACTURER, Build.BRAND, map),
            rootProfile = RootEnvironmentProfile.parse(map["profile"].orEmpty()),
            offsetMode = map["mode"] ?: "—",
            supportsHotReload = map["runtime_key"] == "1",
            attachedProbes = if (map["running"] == "1") optInt("hooks") ?: optInt("probes") ?: 0 else 0,
            moduleInstalled = map["mod"] == "1",
            moduleVersion = map["ver"]?.takeIf { it.isNotEmpty() },
            batteryWhitelisted = map["wl"] == "1",
        )
    }

    suspend fun savedToml(): ByteArray {
        val result = RootShell.exec("""base64 < "$CONFIG_TOML" """)
        check(result.exitCode == 0)
        return Base64.decode(result.stdout, Base64.DEFAULT)
    }

    suspend fun validateBackup(toml: ByteArray): CredGuardConfig {
        val encoded = Base64.encodeToString(toml, Base64.NO_WRAP)
        val tmp = "$DATA_DIR/config.import"
        val script = """
            set -e
            trap 'rm -f "$tmp"' EXIT
            base64 -d > "$tmp" <<'CG_TOML'
            $encoded
            CG_TOML
            "$BIN" --config "$tmp" --validate-config-json
        """.trimIndent()
        val result = RootShell.exec(script)
        require(result.exitCode == 0)
        return CredGuardConfig.fromJson(JSONObject(result.stdout))
    }

    suspend fun fetchConfig(): CredGuardConfig = CredGuardConfig.fromJson(readConfigObject())

    private suspend fun readConfigObject(): JSONObject {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --dump-config-json", timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Config read failed (${res.exitCode})" } })
        }
        val start = res.stdout.indexOf('{')
        val end = res.stdout.lastIndexOf('}')
        if (start < 0 || end <= start) {
            error("Invalid JSON config output")
        }
        return JSONObject(res.stdout.substring(start, end + 1))
    }

    suspend fun fetchAutoAllowedEntries(): List<AutoAllowEntry> {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --list-auto-allow-json", timeoutMs = 8_000L)
        if (res.exitCode != 0) {
            return emptyList()
        }
        return AutoAllowEntry.fromJsonArray(res.stdout)
    }

    class ModuleUpgradeRequired : IllegalStateException()

    // Older daemons ignore unknown JSON fields. Never claim that a disabled monitor
    // or suppression rule has taken effect if the installed module cannot store it.
    internal fun supportsPolicy(cfg: CredGuardConfig, supported: JSONObject): Boolean =
        (cfg.watchUidEscalation || supported.has("watch_uid_escalation")) &&
            (cfg.suppressionEnabled || supported.has("suppression_enabled"))

    /** Returns true after an active daemon reload, false if only the saved file changed. */
    suspend fun saveConfigAndReload(cfg: CredGuardConfig): Boolean {
        if ((!cfg.watchUidEscalation || !cfg.suppressionEnabled) && !supportsPolicy(cfg, readConfigObject())) {
            throw ModuleUpgradeRequired()
        }
        val b64 = Base64.encodeToString(cfg.toJson().toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val tmpJson = "$DATA_DIR/config.new.json"
        val script = """
            set -e
            mkdir -p "$DATA_DIR"
            trap 'rm -f "$tmpJson"' EXIT
            base64 -d > "$tmpJson" <<'CG_CONFIG'
            $b64
            CG_CONFIG
            saved=$("$BIN" --config "$CONFIG_TOML" --write-config-json "$tmpJson")
            key=$(printf '%s\n' "${'$'}saved" | sed -n 's/^kernel_key=//p')
            $daemonLookup
            if [ "${'$'}running" = 0 ]; then echo CG_SAVED_STOPPED; exit 0; fi
            state="$DATA_DIR/runtime"
            current=$(cat "${'$'}state" 2>/dev/null || true)
            if [ -n "${'$'}key" ] && [ "$(echo "${'$'}current" | awk '{print ${'$'}1,${'$'}4}')" = "${'$'}pid ${'$'}key" ]; then
              sh "$MOD_DIR/service.sh" --wake "${'$'}pid"
              kill -HUP "${'$'}pid"
            else
              sh "$MOD_DIR/service.sh" </dev/null >/dev/null 2>&1
              pid=$(cat "$PID_FILE")
              if [ -z "${'$'}key" ]; then
                # Legacy modules do not acknowledge reloads or publish a runtime file.
                sleep 1
                is_daemon "${'$'}pid" || exit 1
                exit 0
              fi
            fi
            n=0
            while [ "${'$'}n" -lt 60 ]; do
              live=$(cat "${'$'}state" 2>/dev/null || true)
              if [ "${'$'}live" != "${'$'}current" ] && [ "$(echo "${'$'}live" | awk '{print ${'$'}1,${'$'}4}')" = "${'$'}pid ${'$'}key" ]; then exit 0; fi
              sleep 0.1
              n=$((n+1))
            done
            echo 'Config written but daemon acknowledgement missing' >&2
            exit 1
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 15_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Save and reload failed (${res.exitCode})" } })
        }
        return res.stdout.trim() != "CG_SAVED_STOPPED"
    }

    suspend fun startOrRestartDaemon() {
        val res = RootShell.exec(
            "sh \"$MOD_DIR/service.sh\" </dev/null >/dev/null 2>&1 && sleep 1",
            timeoutMs = 8_000L,
        )
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Start/restart failed (${res.exitCode})" } })
        }
    }

    suspend fun stopDaemon() {
        val script = """
            if grep -q -- '--stop' "$MOD_DIR/service.sh"; then
              sh "$MOD_DIR/service.sh" --stop
            else
              pid=$(cat "$PID_FILE" 2>/dev/null)
              case "${'$'}pid" in ''|*[!0-9]*|0|1) exit 1 ;; esac
              [ "$(readlink "/proc/${'$'}pid/exe")" = "$BIN" ] && kill -TERM "${'$'}pid"
            fi
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Stop daemon failed (${res.exitCode})" })
        }
    }

    suspend fun sendTestNotification(): String {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --test-notify", timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Test notification failed (${res.exitCode})" } })
        }
        return res.stdout.trim().ifEmpty { "OK" }
    }

    suspend fun resetBaseline() {
        val script = """
            "$BIN" --log "$EVENTS_LOG" --reset-baseline && \
            sh "$MOD_DIR/service.sh" </dev/null >/dev/null 2>&1 && \
            sleep 1
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 8_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Baseline rebuild failed (${res.exitCode})" })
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
            if [ -n "$(getprop ro.mi.os.version.name)$(getprop ro.miui.ui.version.name)" ] &&
               /system/bin/cmd appops get --user 0 "$safePkg" 10008 2>/dev/null | grep -Eqi 'AUTO_START|AUTOSTART|10008:'; then
              /system/bin/cmd appops set --user 0 "$safePkg" 10008 allow >/dev/null 2>&1 || true
            fi
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 5_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Wake whitelist setup failed (${res.exitCode})" })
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
            error(res.stderr.ifBlank { "Hardening toggle failed (${res.exitCode})" })
        }
    }

    suspend fun fetchEvents(limit: Int = 1_000): List<EventRecord> {
        val safeLimit = limit.coerceIn(100, 20_000)
        val timeout = if (safeLimit > 2_000) 12_000L else 6_000L
        val script = """
            {
              [ -f "$EVENTS_LOG_BACKUP" ] && cat "$EVENTS_LOG_BACKUP"
              [ -f "$EVENTS_LOG" ] && cat "$EVENTS_LOG"
            } | tail -n $safeLimit
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = timeout)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Event log read failed (${res.exitCode})" })
        }
        return res.stdout
            .lineSequence()
            .mapNotNull(EventRecord::fromJson)
            .toList()
            .withUniqueKeys()
            .asReversed()
    }

    suspend fun fetchRootPackagesMap(): Map<Int, String> {
        val res = RootShell.exec(
            "awk 'NF>=2 {print \$2, \$1}' /data/system/packages.list 2>/dev/null || true",
            timeoutMs = 5_000L,
        )
        if (res.exitCode != 0) return emptyMap()
        val out = HashMap<Int, String>()
        for (line in res.stdout.lineSequence()) {
            val parts = line.trim().split(' ', limit = 2)
            if (parts.size != 2) continue
            val uid = parts[0].toIntOrNull() ?: continue
            val pkg = parts[1].trim()
            if (pkg.isNotEmpty()) {
                out.putIfAbsent(uid % 100_000, pkg)
            }
        }
        return out
    }

    // Match the daemon's full-UID vs app-ID distinction and keep system IDs out of history cleanup.
    internal fun historyUidCsv(allowedUids: Set<Int>): String =
        allowedUids.filter { it % 100_000 >= 10_000 }.joinToString(",")

    // This program also runs against isolated test fixtures, without root or live logs.
    internal val historyFilter = """
        BEGIN {
          n = split(ids, arr, ",")
          for (i = 1; i <= n; i++) {
            if (arr[i] != "") allow[arr[i] + 0] = 1
          }
        }
        {
          if (index(${'$'}0, "\"suppressed\":true") > 0) next
          if (index(${'$'}0, "\"event\":\"uid_restoration\"") > 0) next
          if (index(${'$'}0, "\"event\":\"uid_escalation\"") > 0 &&
              index(${'$'}0, "\"new_uid\":0") > 0 &&
              (${'$'}0 ~ /"ppid":1[,}]/) &&
              (${'$'}0 ~ /"selinux":"u:r:/) &&
              (${'$'}0 ~ /"exe":"\/(system\/bin|vendor\/bin|odm\/bin|system_ext\/bin|apex)\//) &&
              !(${'$'}0 ~ /(_app:|isolated_app|ephemeral_app|u:r:shell:|u:r:su:|u:r:magisk:|u:r:ksu:|\(deleted\))/)) next
          if (match(${'$'}0, /"old_uid":[0-9]+/)) {
            s = substr(${'$'}0, RSTART + 10, RLENGTH - 10) + 0
            app = s % 100000
            if (s in allow || app in allow) next
          }
          print
        }
    """.trimIndent()

    class LogLockUnavailable : IllegalStateException()

    // A rename would strand a legacy daemon on an unlinked inode. New daemons share
    // this lock across append/rotation and reopen a replaced file before writing.
    private val logEditLock = """
        umask 077
        exec 9>>"$EVENTS_LOG.lock" || exit 75
        # Some Android builds omit the flock applet. Both helpers leave fd 9 locked
        # in the parent shell until the isolated edit script exits.
        flock -n 9 2>/dev/null || "$BIN" --lock-events-fd9 || exit 75
        $daemonLookup
        if [ "${'$'}running" = 1 ]; then
          awk -v pid="${'$'}pid" '${'$'}1 == pid && ${'$'}6 == "log-lock-v1" { ok=1 } END { exit !ok }' \
            "$DATA_DIR/runtime" || exit 75
        fi
    """.trimIndent()

    private suspend fun editLogs(script: String): ExecResult {
        val result = RootShell.exec("$logEditLock\n$script", timeoutMs = 10_000L)
        if (result.exitCode == 75) throw LogLockUnavailable()
        return result
    }

    suspend fun pruneAllowlistedHistory(allowedUids: Set<Int>): Int {
        val idCsv = historyUidCsv(allowedUids)
        val script = """
            trap 'rm -f "$EVENTS_LOG.prune.tmp" "$EVENTS_LOG_BACKUP.prune.tmp"' EXIT
            pruned=0
            prune_one() {
              f="${'$'}1"
              [ -f "${'$'}f" ] || return 0
              tmp="${'$'}f.prune.tmp"
              before=$(wc -l < "${'$'}f" 2>/dev/null || echo 0)
              awk -v ids="$idCsv" '$historyFilter' "${'$'}f" > "${'$'}tmp" || exit 1
              after=$(wc -l < "${'$'}tmp" 2>/dev/null || echo 0)
              mv -f "${'$'}tmp" "${'$'}f" || exit 1
              chmod 600 "${'$'}f" 2>/dev/null || true
              pruned=$((pruned + before - after))
            }
            prune_one "$EVENTS_LOG"
            prune_one "$EVENTS_LOG_BACKUP"
            echo "${'$'}pruned"
        """.trimIndent()
        val res = editLogs(script)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Prune allowlisted history failed (${res.exitCode})" })
        }
        return res.stdout.trim().lines().lastOrNull()?.trim()?.toIntOrNull() ?: 0
    }

    suspend fun fetchDaemonLog(lines: Int = 200): String {
        val safeLines = lines.coerceIn(50, 5_000)
        val res = RootShell.exec(
            "[ -f \"$DAEMON_LOG\" ] && tail -n $safeLines \"$DAEMON_LOG\" || true",
            timeoutMs = 6_000L,
        )
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Daemon log read failed (${res.exitCode})" })
        }
        return res.stdout.trim()
    }

    suspend fun clearEvents() {
        val res = editLogs(": > \"$EVENTS_LOG\" && rm -f \"$EVENTS_LOG_BACKUP\"")
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Clear events failed (${res.exitCode})" })
        }
    }

    /**
     * Collects complete diagnostic files from `/data/adb/credguard` plus device/kernel/SELinux
     * info and resolved `UID -> App` mappings into a local ZIP archive.
     */
    suspend fun buildDiagnosticZip(
        context: Context,
        targetFile: File,
        status: DaemonStatus,
        config: CredGuardConfig,
        autoAllowed: List<AutoAllowEntry>,
    ): Long = withContext(Dispatchers.IO) {
        val script = """
            emit_b64() {
              key="$1"
              file="$2"
              printf '===BEGIN:%s===\n' "${'$'}key"
              if [ -f "${'$'}file" ]; then
                base64 "${'$'}file" 2>/dev/null || true
              fi
              printf '\n===END:%s===\n' "${'$'}key"
            }
            printf '===BEGIN:UNAME===\n'
            uname -a 2>/dev/null || true
            printf '\n===END:UNAME===\n'
            printf '===BEGIN:CHECK_ENV===\n'
            "$BIN" --check-env 2>&1 || true
            printf '\n===END:CHECK_ENV===\n'
            printf '===BEGIN:AUTO_ALLOW===\n'
            "$BIN" --config "$CONFIG_TOML" --list-auto-allow-json 2>/dev/null || true
            printf '\n===END:AUTO_ALLOW===\n'
            emit_b64 EVENTS "$EVENTS_LOG"
            emit_b64 EVENTS1 "$EVENTS_LOG_BACKUP"
            emit_b64 DAEMON_LOG "$DAEMON_LOG"
            emit_b64 CONFIG "$CONFIG_TOML"
            emit_b64 BASELINE "$BASELINE_JSON"
        """.trimIndent()

        val res = RootShell.exec(script, timeoutMs = 15_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { "Failed to collect diagnostic files (${res.exitCode})" })
        }

        val sections = parseDelimitedSections(res.stdout)
        val uname = sections["UNAME"].orEmpty().trim()
        val checkEnv = sections["CHECK_ENV"].orEmpty().trim()
        val autoAllowJson = sections["AUTO_ALLOW"].orEmpty().trim()
        val eventsBytes = decodeBase64Section(sections["EVENTS"])
        val events1Bytes = decodeBase64Section(sections["EVENTS1"])
        val daemonBytes = decodeBase64Section(sections["DAEMON_LOG"])
        val configBytes = decodeBase64Section(sections["CONFIG"])
        val baselineBytes = decodeBase64Section(sections["BASELINE"])

        // Collect all UIDs referenced in events and allowlists for offline-readable summary.txt.
        val uids = LinkedHashSet<Int>()
        uids.addAll(config.allowedEscalationUids)
        uids.addAll(autoAllowed.map { it.appId })
        val liveAuto = AutoAllowEntry.fromJsonArray(autoAllowJson).ifEmpty { autoAllowed }
        uids.addAll(liveAuto.map { it.appId })

        val uidRegex = Regex(""""(?:old_uid|new_uid)":(\d+)""")
        for (bytes in listOf(eventsBytes, events1Bytes)) {
            if (bytes.isEmpty()) continue
            val text = bytes.toString(Charsets.UTF_8)
            for (m in uidRegex.findAll(text)) {
                m.groupValues.getOrNull(1)?.toIntOrNull()?.let { uids.add(it) }
            }
        }
        val rootHints = buildMap {
            putAll(runCatching { fetchRootPackagesMap() }.getOrDefault(emptyMap()))
            for (entry in liveAuto) {
                if (entry.packageName.isNotBlank()) put(entry.appId, entry.packageName)
            }
        }
        val resolved = AppInfoResolver.resolveAll(context, uids, rootHints)

        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        val summary = buildString {
            appendLine("=== CredGuard Diagnostic Summary ===")
            appendLine("Exported At     : $nowStr")
            appendLine("App Package     : ${context.packageName}")
            appendLine("Module Version  : ${status.moduleVersion ?: "not installed"}")
            appendLine("Device          : ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android         : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Kernel          : $uname")
            appendLine()
            appendLine("--- Daemon Status ---")
            appendLine("Running         : ${status.running}")
            appendLine("PID             : ${status.pid ?: "-"}")
            appendLine("RSS (KB)        : ${status.rssKb ?: "-"}")
            appendLine("OOM Score Adj   : ${status.oomScoreAdj ?: "-"}")
            appendLine("Cgroup v2       : ${status.cgroupV2 ?: "-"}")
            appendLine("SELinux Mode    : ${status.selinuxMode}")
            appendLine("Attached Probes : ${status.attachedProbes}")
            appendLine("Enhanced Mode   : ${config.enhancedMode}")
            appendLine("Raw sys_exit    : ${config.watchRawSysExit}")
            appendLine("SELinux Poll(s) : ${config.selinuxPollSecs}")
            appendLine("Hardening Flag  : ${status.hardeningEnabled}")
            appendLine("Battery Exempt  : ${status.batteryWhitelisted}")
            appendLine("Total Events    : ${status.totalEvents} (critical: ${status.criticalEvents})")
            appendLine("Baseline Count  : ${status.baselineCount}")
            appendLine()
            appendLine("--- Environment Check (--check-env) ---")
            appendLine(checkEnv.ifBlank { "(unavailable)" })
            appendLine()
            appendLine("--- Auto-Allowlisted Trusted Apps (${liveAuto.size}) ---")
            if (liveAuto.isEmpty()) {
                appendLine("(none)")
            } else {
                for (entry in liveAuto) {
                    val label = resolved[entry.appId]?.label ?: entry.packageName
                    appendLine("app_id=${entry.appId} | source=${entry.source} | pkg=${entry.packageName} | label=$label")
                }
            }
            appendLine()
            appendLine("--- Manual Escalation UID Allowlist (${config.allowedEscalationUids.size}) ---")
            if (config.allowedEscalationUids.isEmpty()) {
                appendLine("(none)")
            } else {
                for (uid in config.allowedEscalationUids) {
                    val info = resolved[uid]
                    appendLine("uid=$uid | label=${info?.label ?: "-"} | pkg=${info?.packageName ?: "-"}")
                }
            }
            appendLine()
            appendLine("--- Resolved UID Reference Table (${resolved.size}) ---")
            for ((uid, info) in resolved.toSortedMap()) {
                appendLine("$uid => ${info.label}${info.packageName?.let { " ($it)" }.orEmpty()}")
            }
        }

        targetFile.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetFile))).use { zos ->
            fun addEntry(name: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
            addEntry("summary.txt", summary.toByteArray(Charsets.UTF_8))
            addEntry("events.jsonl", eventsBytes)
            if (events1Bytes.isNotEmpty()) {
                addEntry("events.jsonl.1", events1Bytes)
            }
            addEntry("daemon.log", daemonBytes)
            if (configBytes.isNotEmpty()) {
                addEntry("config.toml", configBytes)
            }
            if (baselineBytes.isNotEmpty()) {
                addEntry("baseline.json", baselineBytes)
            }
            if (autoAllowJson.isNotEmpty()) {
                addEntry("auto_allow.json", autoAllowJson.toByteArray(Charsets.UTF_8))
            }
        }
        targetFile.length()
    }

    fun writeFilteredEventsJsonl(events: List<EventRecord>, out: OutputStream): Long {
        val buffered = out.buffered()
        var size = 0L
        for (event in events) {
            val record = runCatching { JSONObject(event.rawJson).toString() }.getOrDefault(event.rawJson)
            val bytes = record.toByteArray(Charsets.UTF_8)
            buffered.write(bytes)
            buffered.write(10) // LF, including after the final record.
            size += bytes.size + 1L
        }
        buffered.flush()
        return size
    }

    private fun parseDelimitedSections(stdout: String): Map<String, String> {
        val result = HashMap<String, String>()
        var currentKey: String? = null
        val buf = StringBuilder()
        for (line in stdout.lineSequence()) {
            when {
                line.startsWith("===BEGIN:") && line.endsWith("===") -> {
                    currentKey = line.removePrefix("===BEGIN:").removeSuffix("===")
                    buf.setLength(0)
                }
                line.startsWith("===END:") && line.endsWith("===") -> {
                    val key = line.removePrefix("===END:").removeSuffix("===")
                    if (key == currentKey) {
                        result[key] = buf.toString()
                    }
                    currentKey = null
                    buf.setLength(0)
                }
                currentKey != null -> {
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(line)
                }
            }
        }
        return result
    }

    private fun decodeBase64Section(section: String?): ByteArray {
        val clean = section?.replace(Regex("\\s+"), "").orEmpty()
        if (clean.isEmpty()) return ByteArray(0)
        return runCatching { Base64.decode(clean, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
    }
}
