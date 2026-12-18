package com.credguard.app.data

import org.json.JSONArray
import org.json.JSONObject

enum class MainTab(val route: String, val label: String) {
    OVERVIEW("overview", "总览"),
    SCOPE("scope", "范围"),
    POLICY("policy", "策略"),
    LOGS("logs", "日志"),
}

enum class PresetId {
    STRICT,
    BALANCED,
    MINIMAL,
}

data class GranularityPreset(
    val id: PresetId,
    val label: String,
    val description: String,
)

val ALL_SYSCALLS = listOf(
    "io_uring_setup",
    "userfaultfd",
    "bpf",
    "ptrace",
    "memfd_create",
    "perf_event_open",
    "unshare",
    "splice",
)

val ALL_NOTIFY_EVENTS = listOf(
    "uid_escalation",
    "commit_creds_escalation",
    "module_load",
    "selinux_write_enforce",
    "selinux_permissive_initial",
    "selinux_became_permissive",
    "privileged_exec",
    "ktls_attach",
    "file_integrity_mismatch",
    "io_uring_setup",
    "userfaultfd",
    "bpf",
    "ptrace",
    "memfd_create",
    "perf_event_open",
    "unshare",
    "splice",
)

val DEFAULT_INTEGRITY_FILES = listOf(
    "/system/bin/iptables",
    "/system/bin/iptables-restore",
    "/system/bin/sh",
    "/apex/com.android.runtime/bin/crash_dump64",
    "/system/lib64/libc++.so",
)

val DEFAULT_PARENT_DAEMONS = listOf(
    "netd",
    "iptables",
    "iptables-restore",
    "ip6tables-restore",
    "crash_dump64",
    "system_server",
    "servicemanager",
    "zygote64",
)

val DEFAULT_SUSPICIOUS_PREFIXES = listOf(
    "/data/local/tmp/",
    "/dev/",
    "/sdcard/",
    "/storage/",
    "memfd:",
)

val DEFAULT_ALLOWED_EXES = listOf(
    "/system/bin/su",
    "/debug_ramdisk/su",
    "/data/adb/ksud",
    "/data/adb/ksu/bin/ksud",
    "/data/adb/magisk/magisk",
    "/data/adb/ap/bin/apd",
)

val GRANULARITY_PRESETS = listOf(
    GranularityPreset(
        id = PresetId.STRICT,
        label = "严格全监控",
        description = "覆盖 App / Shell / System / Isolated、全部 8 类系统调用、LKM、kTLS 与实时完整性校验",
    ),
    GranularityPreset(
        id = PresetId.BALANCED,
        label = "均衡日常 (推荐)",
        description = "覆盖 App / Shell / Isolated + 全部高危链监控，并启用 ART 启动降噪与按 UID+comm 合并",
    ),
    GranularityPreset(
        id = PresetId.MINIMAL,
        label = "仅核心提权",
        description = "只保留 UID 提权、LKM、SELinux 与异常特权执行，关闭高频 syscall 采样实现最低功耗",
    ),
)

data class CredGuardConfig(
    val watchShellUid: Boolean = true,
    val watchSystemUid: Boolean = false,
    val watchIsolatedUid: Boolean = true,
    val uidMin: Int = 10_000,
    val uidMax: Int = 99_999,
    val targetUidMax: Int = 9_999,
    val watchRawSysExit: Boolean = true,
    val watchModuleLoad: Boolean = true,
    val watchSelinuxWrite: Boolean = true,
    val watchKtls: Boolean = true,
    val watchPrivilegedExec: Boolean = true,
    val logAllPrivilegedExec: Boolean = false,
    val watchedSyscalls: List<String> = ALL_SYSCALLS,
    val rateLimitSecs: Long = 10L,
    val rateLimitByUidComm: Boolean = true,
    val suppressArtStartupNoise: Boolean = true,
    val maxLogBytes: Long = 5L * 1024L * 1024L,
    val selinuxPollSecs: Long = 5L,
    val integrityPollSecs: Long = 15L,
    val integrityFiles: List<String> = DEFAULT_INTEGRITY_FILES,
    val watchedParentDaemons: List<String> = DEFAULT_PARENT_DAEMONS,
    val suspiciousExecPrefixes: List<String> = DEFAULT_SUSPICIOUS_PREFIXES,
    val notifyEnabled: Boolean = true,
    val notifyAppPackage: String = "com.credguard.app",
    val notifyFallbackShell: Boolean = true,
    val notifyMinSeverity: String = "critical",
    val notifyCooldownSecs: Long = 3L,
    val notifyTagMode: String = "per_event",
    val notifyEvents: List<String> = emptyList(),
    val allowedEscalationUids: List<Int> = emptyList(),
    val allowedEscalationExes: List<String> = DEFAULT_ALLOWED_EXES,
    val allowedEscalationComms: List<String> = emptyList(),
    val allowedSyscallComms: Map<String, List<String>> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("watch_shell_uid", watchShellUid)
        put("watch_system_uid", watchSystemUid)
        put("watch_isolated_uid", watchIsolatedUid)
        put("uid_min", uidMin)
        put("uid_max", uidMax)
        put("target_uid_max", targetUidMax)
        put("watch_raw_sys_exit", watchRawSysExit)
        put("watch_module_load", watchModuleLoad)
        put("watch_selinux_write", watchSelinuxWrite)
        put("watch_ktls", watchKtls)
        put("watch_privileged_exec", watchPrivilegedExec)
        put("log_all_privileged_exec", logAllPrivilegedExec)
        put("watched_syscalls", JSONArray(watchedSyscalls))
        put("rate_limit_secs", rateLimitSecs)
        put("rate_limit_by_uid_comm", rateLimitByUidComm)
        put("suppress_art_startup_noise", suppressArtStartupNoise)
        put("max_log_bytes", maxLogBytes)
        put("selinux_poll_secs", selinuxPollSecs)
        put("integrity_poll_secs", integrityPollSecs)
        put("integrity_files", JSONArray(integrityFiles))
        put("watched_parent_daemons", JSONArray(watchedParentDaemons))
        put("suspicious_exec_prefixes", JSONArray(suspiciousExecPrefixes))
        put("notify_enabled", notifyEnabled)
        put("notify_app_package", notifyAppPackage)
        put("notify_fallback_shell", notifyFallbackShell)
        put("notify_min_severity", notifyMinSeverity)
        put("notify_cooldown_secs", notifyCooldownSecs)
        put("notify_tag_mode", notifyTagMode)
        put("notify_events", JSONArray(notifyEvents))
        put("allowed_escalation_uids", JSONArray(allowedEscalationUids))
        put("allowed_escalation_exes", JSONArray(allowedEscalationExes))
        put("allowed_escalation_comms", JSONArray(allowedEscalationComms))
        put("allowed_syscall_comms", JSONObject().apply {
            for ((k, v) in allowedSyscallComms) {
                put(k, JSONArray(v))
            }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): CredGuardConfig {
            val def = CredGuardConfig()
            val syscallCommsObj = obj.optJSONObject("allowed_syscall_comms")
            val syscallComms = buildMap<String, List<String>> {
                if (syscallCommsObj != null) {
                    val keys = syscallCommsObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val arr = syscallCommsObj.optJSONArray(key)
                        if (arr != null) {
                            put(key, arr.toStringList())
                        }
                    }
                }
            }
            return CredGuardConfig(
                watchShellUid = obj.optBoolean("watch_shell_uid", def.watchShellUid),
                watchSystemUid = obj.optBoolean("watch_system_uid", def.watchSystemUid),
                watchIsolatedUid = obj.optBoolean("watch_isolated_uid", def.watchIsolatedUid),
                uidMin = obj.optInt("uid_min", def.uidMin),
                uidMax = obj.optInt("uid_max", def.uidMax),
                targetUidMax = obj.optInt("target_uid_max", def.targetUidMax),
                watchRawSysExit = obj.optBoolean("watch_raw_sys_exit", def.watchRawSysExit),
                watchModuleLoad = obj.optBoolean("watch_module_load", def.watchModuleLoad),
                watchSelinuxWrite = obj.optBoolean("watch_selinux_write", def.watchSelinuxWrite),
                watchKtls = obj.optBoolean("watch_ktls", def.watchKtls),
                watchPrivilegedExec = obj.optBoolean("watch_privileged_exec", def.watchPrivilegedExec),
                logAllPrivilegedExec = obj.optBoolean("log_all_privileged_exec", def.logAllPrivilegedExec),
                watchedSyscalls = obj.optJSONArray("watched_syscalls")?.toStringList() ?: def.watchedSyscalls,
                rateLimitSecs = obj.optLong("rate_limit_secs", def.rateLimitSecs),
                rateLimitByUidComm = obj.optBoolean("rate_limit_by_uid_comm", def.rateLimitByUidComm),
                suppressArtStartupNoise = obj.optBoolean("suppress_art_startup_noise", def.suppressArtStartupNoise),
                maxLogBytes = obj.optLong("max_log_bytes", def.maxLogBytes),
                selinuxPollSecs = obj.optLong("selinux_poll_secs", def.selinuxPollSecs),
                integrityPollSecs = obj.optLong("integrity_poll_secs", def.integrityPollSecs),
                integrityFiles = obj.optJSONArray("integrity_files")?.toStringList() ?: def.integrityFiles,
                watchedParentDaemons = obj.optJSONArray("watched_parent_daemons")?.toStringList() ?: def.watchedParentDaemons,
                suspiciousExecPrefixes = obj.optJSONArray("suspicious_exec_prefixes")?.toStringList() ?: def.suspiciousExecPrefixes,
                notifyEnabled = obj.optBoolean("notify_enabled", def.notifyEnabled),
                notifyAppPackage = obj.optStringOrNull("notify_app_package") ?: def.notifyAppPackage,
                notifyFallbackShell = obj.optBoolean("notify_fallback_shell", def.notifyFallbackShell),
                notifyMinSeverity = obj.optStringOrNull("notify_min_severity") ?: def.notifyMinSeverity,
                notifyCooldownSecs = obj.optLong("notify_cooldown_secs", def.notifyCooldownSecs),
                notifyTagMode = obj.optStringOrNull("notify_tag_mode") ?: def.notifyTagMode,
                notifyEvents = obj.optJSONArray("notify_events")?.toStringList() ?: def.notifyEvents,
                allowedEscalationUids = obj.optJSONArray("allowed_escalation_uids")?.toIntList() ?: def.allowedEscalationUids,
                allowedEscalationExes = obj.optJSONArray("allowed_escalation_exes")?.toStringList() ?: def.allowedEscalationExes,
                allowedEscalationComms = obj.optJSONArray("allowed_escalation_comms")?.toStringList() ?: def.allowedEscalationComms,
                allowedSyscallComms = syscallComms,
            )
        }
    }
}

fun applyPreset(cfg: CredGuardConfig, preset: PresetId): CredGuardConfig = when (preset) {
    PresetId.STRICT -> cfg.copy(
        watchShellUid = true,
        watchSystemUid = true,
        watchIsolatedUid = true,
        uidMin = 1_000,
        uidMax = 99_999,
        targetUidMax = 9_999,
        watchRawSysExit = true,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = true,
        watchPrivilegedExec = true,
        watchedSyscalls = ALL_SYSCALLS,
        suppressArtStartupNoise = false,
        rateLimitSecs = 5L,
        integrityPollSecs = 10L,
        selinuxPollSecs = 3L,
    )
    PresetId.BALANCED -> cfg.copy(
        watchShellUid = true,
        watchSystemUid = false,
        watchIsolatedUid = true,
        uidMin = 10_000,
        uidMax = 99_999,
        targetUidMax = 9_999,
        watchRawSysExit = true,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = true,
        watchPrivilegedExec = true,
        watchedSyscalls = ALL_SYSCALLS,
        suppressArtStartupNoise = true,
        rateLimitByUidComm = true,
        rateLimitSecs = 10L,
        integrityPollSecs = 15L,
        selinuxPollSecs = 5L,
    )
    PresetId.MINIMAL -> cfg.copy(
        watchShellUid = true,
        watchSystemUid = false,
        watchIsolatedUid = true,
        uidMin = 10_000,
        uidMax = 99_999,
        targetUidMax = 0,
        watchRawSysExit = true,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = false,
        watchPrivilegedExec = true,
        watchedSyscalls = emptyList(),
        suppressArtStartupNoise = true,
        rateLimitByUidComm = true,
        rateLimitSecs = 15L,
        integrityPollSecs = 30L,
        selinuxPollSecs = 10L,
    )
}

fun inferPreset(cfg: CredGuardConfig): PresetId? = when {
    cfg.watchSystemUid &&
        cfg.uidMin == 1_000 &&
        cfg.watchedSyscalls.size == ALL_SYSCALLS.size &&
        !cfg.suppressArtStartupNoise -> PresetId.STRICT
    !cfg.watchSystemUid &&
        cfg.watchShellUid &&
        cfg.uidMin == 10_000 &&
        cfg.uidMax == 99_999 &&
        cfg.watchedSyscalls.size == ALL_SYSCALLS.size &&
        cfg.suppressArtStartupNoise -> PresetId.BALANCED
    !cfg.watchSystemUid &&
        cfg.watchedSyscalls.isEmpty() &&
        cfg.targetUidMax == 0 -> PresetId.MINIMAL
    else -> null
}

data class ResolvedAppInfo(
    val uid: Int,
    val label: String,
    val packageName: String? = null,
    val isSystem: Boolean = false,
)

data class DaemonStatus(
    val running: Boolean = false,
    val pid: Int? = null,
    val rssKb: Int? = null,
    val oomScoreAdj: Int? = null,
    val cgroupV2: String? = null,
    val selinuxMode: String = "Unknown",
    val bpffs: Boolean = false,
    val tracefs: Boolean = false,
    val btf: Boolean = false,
    val hardeningEnabled: Boolean = false,
    val baselineCount: Int = 0,
    val totalEvents: Int = 0,
    val criticalEvents: Int = 0,
    val attachedProbes: Int = 0,
    val moduleInstalled: Boolean = false,
    val moduleVersion: String? = null,
    val batteryWhitelisted: Boolean = false,
)

data class ProcSnapshot(
    val cmdline: String? = null,
    val exe: String? = null,
    val ppid: Int? = null,
    val selinux: String? = null,
    val statusUid: String? = null,
    val parentComm: String? = null,
    val parentExe: String? = null,
    val parentSelinux: String? = null,
    val notableFds: List<String> = emptyList(),
)

data class IntegrityViolation(
    val path: String,
    val expectedSha256: String,
    val actualSha256: String,
)

data class EventRecord(
    val unixTsMs: Long,
    val ktimeNs: Long? = null,
    val severity: String,
    val event: String,
    val reason: String? = null,
    val pid: Int? = null,
    val tid: Int? = null,
    val oldUid: Int? = null,
    val newUid: Int? = null,
    val gid: Int? = null,
    val comm: String? = null,
    val suppressed: Boolean = false,
    val suppressedRepeats: Long? = null,
    val selinuxEnforce: Int? = null,
    val integrity: IntegrityViolation? = null,
    val proc: ProcSnapshot? = null,
    val rawJson: String,
) {
    companion object {
        fun fromJson(line: String): EventRecord? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null
            return try {
                val obj = JSONObject(trimmed)
                val procObj = obj.optJSONObject("proc")
                val proc = procObj?.let {
                    ProcSnapshot(
                        cmdline = it.optStringOrNull("cmdline"),
                        exe = it.optStringOrNull("exe"),
                        ppid = it.optIntOrNull("ppid"),
                        selinux = it.optStringOrNull("selinux"),
                        statusUid = it.optStringOrNull("status_uid"),
                        parentComm = it.optStringOrNull("parent_comm"),
                        parentExe = it.optStringOrNull("parent_exe"),
                        parentSelinux = it.optStringOrNull("parent_selinux"),
                        notableFds = it.optJSONArray("notable_fds")?.toStringList().orEmpty(),
                    )
                }
                val intObj = obj.optJSONObject("integrity")
                val integrity = intObj?.let {
                    IntegrityViolation(
                        path = it.optString("path", ""),
                        expectedSha256 = it.optString("expected_sha256", ""),
                        actualSha256 = it.optString("actual_sha256", ""),
                    )
                }
                EventRecord(
                    unixTsMs = obj.optLong("unix_ts_ms", 0L),
                    ktimeNs = obj.optLongOrNull("ktime_ns"),
                    severity = obj.optString("severity", "info"),
                    event = obj.optString("event", "unknown"),
                    reason = obj.optStringOrNull("reason"),
                    pid = obj.optIntOrNull("pid"),
                    tid = obj.optIntOrNull("tid"),
                    oldUid = obj.optIntOrNull("old_uid"),
                    newUid = obj.optIntOrNull("new_uid"),
                    gid = obj.optIntOrNull("gid"),
                    comm = obj.optStringOrNull("comm"),
                    suppressed = obj.optBoolean("suppressed", false),
                    suppressedRepeats = obj.optLongOrNull("suppressed_repeats"),
                    selinuxEnforce = obj.optIntOrNull("selinux_enforce"),
                    integrity = integrity,
                    proc = proc,
                    rawJson = obj.toString(2),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key)

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONArray.toStringList(): List<String> = List(length()) { optString(it) }

private fun JSONArray.toIntList(): List<Int> = buildList(length()) {
    for (i in 0 until length()) {
        add(optInt(i))
    }
}
