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
            else
              pid=""
              for cand in $(pidof credguard 2>/dev/null || true); do
                if [ "$(cat "/proc/${'$'}cand/comm" 2>/dev/null || true)" = "credguard" ] && kill -0 "${'$'}cand" 2>/dev/null; then
                  pid="${'$'}cand"
                  running=1
                  break
                fi
              done
            fi
            if [ "${'$'}running" = "1" ]; then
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
            attachedProbes = optInt("probes") ?: 0,
            moduleInstalled = map["mod"] == "1",
            moduleVersion = map["ver"]?.takeIf { it.isNotEmpty() },
            batteryWhitelisted = map["wl"] == "1",
        )
    }

    suspend fun fetchConfig(): CredGuardConfig {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --dump-config-json", timeoutMs = 6_000L)
        if (res.exitCode != 0) {
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Config read failed (${res.exitCode})" } })
        }
        val start = res.stdout.indexOf('{')
        val end = res.stdout.lastIndexOf('}')
        if (start < 0 || end <= start) {
            error("Invalid JSON config output")
        }
        return CredGuardConfig.fromJson(JSONObject(res.stdout.substring(start, end + 1)))
    }

    suspend fun fetchAutoAllowedEntries(): List<AutoAllowEntry> {
        val res = RootShell.exec("\"$BIN\" --config \"$CONFIG_TOML\" --list-auto-allow-json", timeoutMs = 8_000L)
        if (res.exitCode != 0) {
            return emptyList()
        }
        return AutoAllowEntry.fromJsonArray(res.stdout)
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
            error(res.stderr.ifBlank { res.stdout.ifBlank { "Save and reload failed (${res.exitCode})" } })
        }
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

    suspend fun pruneAllowlistedHistory(allowedAppIds: Set<Int>): Int {
        val idCsv = allowedAppIds
            .map { it % 100_000 }
            .filter { it >= 10_000 }
            .distinct()
            .joinToString(",")
        val script = """
            pruned=0
            prune_one() {
              f="${'$'}1"
              [ -f "${'$'}f" ] || return 0
              tmp="${'$'}f.prune.tmp"
              before=$(wc -l < "${'$'}f" 2>/dev/null || echo 0)
              awk -v ids="$idCsv" '
                BEGIN {
                  n = split(ids, arr, ",")
                  for (i = 1; i <= n; i++) {
                    if (arr[i] != "") allow[arr[i] + 0] = 1
                  }
                }
                {
                  if (index(${'$'}0, "\"suppressed\":true") > 0) next
                  if (index(${'$'}0, "\"event\":\"uid_restoration\"") > 0) next
                  if (index(${'$'}0, "\"event\":\"uid_escalation\"") > 0 && index(${'$'}0, "\"new_uid\":0") > 0 && index(${'$'}0, "\"ppid\":1") > 0 && (${'$'}0 ~ /"exe":"\/(system\/bin|vendor\/bin|odm\/bin|system_ext\/bin|apex)\//) && !(${'$'}0 ~ /(_app:|isolated_app|ephemeral_app|u:r:shell:|u:r:su:|u:r:magisk:|u:r:ksu:|\(deleted\))/)) next
                  if (match(${'$'}0, /"old_uid":[0-9]+/)) {
                    s = substr(${'$'}0, RSTART + 10, RLENGTH - 10) + 0
                    app = s % 100000
                    if (app in allow) next
                  }
                  print
                }
              ' "${'$'}f" > "${'$'}tmp"
              after=$(wc -l < "${'$'}tmp" 2>/dev/null || echo 0)
              mv -f "${'$'}tmp" "${'$'}f"
              chmod 600 "${'$'}f" 2>/dev/null || true
              pruned=$((pruned + before - after))
            }
            prune_one "$EVENTS_LOG"
            prune_one "$EVENTS_LOG_BACKUP"
            echo "${'$'}pruned"
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 10_000L)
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
        val res = RootShell.exec(": > \"$EVENTS_LOG\" && rm -f \"$EVENTS_LOG_BACKUP\"", timeoutMs = 5_000L)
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
        val text = events.joinToString("\n") { ev ->
            runCatching { JSONObject(ev.rawJson).toString() }.getOrDefault(ev.rawJson)
        }
        val bytes = if (text.isEmpty()) ByteArray(0) else "$text\n".toByteArray(Charsets.UTF_8)
        out.write(bytes)
        out.flush()
        return bytes.size.toLong()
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
