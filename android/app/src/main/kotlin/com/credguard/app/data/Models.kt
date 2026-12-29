package com.credguard.app.data

import android.annotation.SuppressLint
import androidx.annotation.StringRes
import com.credguard.app.R
import org.json.JSONArray
import org.json.JSONObject

enum class MainTab(val route: String, @param:StringRes val labelRes: Int) {
    OVERVIEW("overview", R.string.tab_overview),
    SCOPE("scope", R.string.tab_scope),
    POLICY("policy", R.string.tab_policy),
    LOGS("logs", R.string.tab_logs),
}

enum class PresetId {
    BALANCED,
    MINIMAL,
    STRICT,
}

data class GranularityPreset(
    val id: PresetId,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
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
    "cap_escalation",
    "seccomp_bypass",
    "uid_restoration",
    "module_load",
    "selinux_write_enforce",
    "selinux_permissive_initial",
    "selinux_permissive",
    "privileged_exec",
    "ktls_attach",
    "file_integrity_mismatch",
    "root_persistence_tamper",
    "root_grant_changed",
    "usermodehelper_tamper",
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

// Literal process-path patterns shared with module/config.toml, never used for Android file I/O.
@SuppressLint("SdCardPath")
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
    "/data/adb/magisk/magisk64",
    "/data/adb/magisk/magisk32",
    "/data/adb/ap/bin/apd",
)

val GRANULARITY_PRESETS = listOf(
    GranularityPreset(
        id = PresetId.BALANCED,
        labelRes = R.string.preset_balanced_label,
        descriptionRes = R.string.preset_balanced_desc,
    ),
    GranularityPreset(
        id = PresetId.MINIMAL,
        labelRes = R.string.preset_minimal_label,
        descriptionRes = R.string.preset_minimal_desc,
    ),
    GranularityPreset(
        id = PresetId.STRICT,
        labelRes = R.string.preset_strict_label,
        descriptionRes = R.string.preset_strict_desc,
    ),
)

data class CredGuardConfig(
    val watchShellUid: Boolean = true,
    val watchUidEscalation: Boolean = true,
    val suppressionEnabled: Boolean = true,
    val watchSystemUid: Boolean = false,
    val watchIsolatedUid: Boolean = true,
    val uidMin: Int = 10_000,
    val uidMax: Int = 99_999,
    val targetUidMax: Int = 9_999,
    val watchRawSysExit: Boolean = false,
    val watchModuleLoad: Boolean = true,
    val watchSelinuxWrite: Boolean = true,
    val watchKtls: Boolean = true,
    val watchPrivilegedExec: Boolean = true,
    val logAllPrivilegedExec: Boolean = false,
    val watchCapAndSeccomp: Boolean = true,
    val watchAdbPersistence: Boolean = true,
    val watchedSyscalls: List<String> = ALL_SYSCALLS,
    val rateLimitSecs: Long = 10L,
    val rateLimitByUidComm: Boolean = true,
    val suppressArtStartupNoise: Boolean = true,
    val maxLogBytes: Long = 5L * 1024L * 1024L,
    val selinuxPollSecs: Long = 0L,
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
    val autoAllowSelfAndManagers: Boolean = true,
    val autoAllowRootGrantedApps: Boolean = true,
    val enhancedMode: Boolean = false,
    val emitUidRestoration: Boolean = true,
    val suppressionRulesRawJson: String? = null,
    val language: String = "auto",
    val allowedEscalationUids: List<Int> = emptyList(),
    val allowedEscalationExes: List<String> = DEFAULT_ALLOWED_EXES,
    val allowedEscalationComms: List<String> = emptyList(),
    val allowedSyscallComms: Map<String, List<String>> = emptyMap(),
) {
    fun requiresReattach(previous: CredGuardConfig): Boolean = with(previous) {
        val next = this@CredGuardConfig
        uidMin != next.uidMin || uidMax != next.uidMax || targetUidMax != next.targetUidMax ||
            watchShellUid != next.watchShellUid || watchSystemUid != next.watchSystemUid ||
            watchIsolatedUid != next.watchIsolatedUid || emitUidRestoration != next.emitUidRestoration ||
            watchCapAndSeccomp != next.watchCapAndSeccomp || watchModuleLoad != next.watchModuleLoad ||
            watchSelinuxWrite != next.watchSelinuxWrite || watchKtls != next.watchKtls ||
            (watchRawSysExit || enhancedMode) != (next.watchRawSysExit || next.enhancedMode) ||
            watchedSyscalls.toSet() != next.watchedSyscalls.toSet()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("watch_shell_uid", watchShellUid)
        put("watch_uid_escalation", watchUidEscalation)
        put("suppression_enabled", suppressionEnabled)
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
        put("watch_cap_and_seccomp", watchCapAndSeccomp)
        put("watch_adb_persistence", watchAdbPersistence)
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
        put("auto_allow_self_and_managers", autoAllowSelfAndManagers)
        put("auto_allow_root_granted_apps", autoAllowRootGrantedApps)
        put("enhanced_mode", enhancedMode)
        put("emit_uid_restoration", emitUidRestoration)
        if (suppressionRulesRawJson != null) {
            runCatching { JSONArray(suppressionRulesRawJson) }.getOrNull()?.let {
                put("suppression_rules", it)
            }
        }
        put("language", language)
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
                watchUidEscalation = obj.optBoolean("watch_uid_escalation", true),
                suppressionEnabled = obj.optBoolean("suppression_enabled", true),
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
                watchCapAndSeccomp = obj.optBoolean("watch_cap_and_seccomp", def.watchCapAndSeccomp),
                watchAdbPersistence = obj.optBoolean("watch_adb_persistence", def.watchAdbPersistence),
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
                autoAllowSelfAndManagers = obj.optBoolean("auto_allow_self_and_managers", def.autoAllowSelfAndManagers),
                autoAllowRootGrantedApps = obj.optBoolean("auto_allow_root_granted_apps", def.autoAllowRootGrantedApps),
                enhancedMode = obj.optBoolean("enhanced_mode", def.enhancedMode),
                emitUidRestoration = obj.optBoolean("emit_uid_restoration", def.emitUidRestoration),
                suppressionRulesRawJson = obj.optJSONArray("suppression_rules")?.toString(),
                language = obj.optStringOrNull("language") ?: def.language,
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
        watchUidEscalation = true,
        watchSystemUid = true,
        watchIsolatedUid = true,
        uidMin = 1_000,
        uidMax = 99_999,
        targetUidMax = 9_999,
        enhancedMode = true,
        watchRawSysExit = true,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = true,
        watchPrivilegedExec = true,
        watchCapAndSeccomp = true,
        watchAdbPersistence = true,
        watchedSyscalls = ALL_SYSCALLS,
        suppressArtStartupNoise = false,
        rateLimitSecs = 5L,
        integrityPollSecs = 10L,
        selinuxPollSecs = 3L,
    )
    PresetId.BALANCED -> cfg.copy(
        watchShellUid = true,
        watchUidEscalation = true,
        watchSystemUid = false,
        watchIsolatedUid = true,
        uidMin = 10_000,
        uidMax = 99_999,
        targetUidMax = 9_999,
        enhancedMode = false,
        watchRawSysExit = false,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = true,
        watchPrivilegedExec = true,
        watchCapAndSeccomp = true,
        watchAdbPersistence = true,
        watchedSyscalls = ALL_SYSCALLS,
        suppressArtStartupNoise = true,
        rateLimitByUidComm = true,
        rateLimitSecs = 10L,
        integrityPollSecs = 15L,
        selinuxPollSecs = 0L,
    )
    PresetId.MINIMAL -> cfg.copy(
        watchShellUid = true,
        watchUidEscalation = true,
        watchSystemUid = false,
        watchIsolatedUid = true,
        uidMin = 10_000,
        uidMax = 99_999,
        targetUidMax = 0,
        enhancedMode = false,
        watchRawSysExit = false,
        watchModuleLoad = true,
        watchSelinuxWrite = true,
        watchKtls = false,
        watchPrivilegedExec = true,
        watchCapAndSeccomp = true,
        watchAdbPersistence = true,
        watchedSyscalls = emptyList(),
        suppressArtStartupNoise = true,
        rateLimitByUidComm = true,
        rateLimitSecs = 15L,
        integrityPollSecs = 30L,
        selinuxPollSecs = 0L,
    )
}

/** A selected preset must never overwrite a custom setting when tapped again. */
fun inferPreset(cfg: CredGuardConfig): PresetId? =
    PresetId.entries.firstOrNull { applyPreset(cfg, it) == cfg }

data class AutoAllowEntry(
    val appId: Int,
    val packageName: String,
    val source: String,
) {
    companion object {
        fun fromJsonArray(raw: String): List<AutoAllowEntry> = runCatching {
            val start = raw.indexOf('[')
            val end = raw.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val arr = JSONArray(raw.substring(start, end + 1))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val appId = o.optInt("app_id", -1)
                    if (appId >= 0) {
                        add(
                            AutoAllowEntry(
                                appId = appId,
                                packageName = o.optString("package", ""),
                                source = o.optString("source", "auto"),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}

@StringRes
fun allowSourceLabelRes(source: String?): Int = when (source) {
    "self_app" -> R.string.allow_src_self
    "root_manager" -> R.string.allow_src_root_manager
    "dynamic_manager" -> R.string.allow_src_dynamic_manager
    "ksu_allowlist" -> R.string.allow_src_ksu
    "magisk_allowlist" -> R.string.allow_src_magisk
    "apatch_allowlist" -> R.string.allow_src_apatch
    "manual_whitelist" -> R.string.allow_src_manual
    "cred_restoration_policy" -> R.string.allow_src_restoration_policy
    "trusted_session", "self_daemon" -> R.string.allow_src_session
    else -> R.string.badge_suppressed
}

data class ResolvedAppInfo(
    val uid: Int,
    val label: String,
    val packageName: String? = null,
    val isSystem: Boolean = false,
)

data class InstalledAppItem(
    val uid: Int,
    val label: String,
    val packageName: String,
    val isSystem: Boolean,
)

data class RootEnvironmentProfile(
    val manager: String = "—",
    val version: String = "",
    val mount: String = "—",
    val susfs: Boolean = false,
    val apatch: Boolean = false,
    val details: String = "",
    val confirmedFamily: Boolean = false,
) {
    companion object {
        fun parse(json: String): RootEnvironmentProfile = runCatching {
            val obj = JSONObject(json)
            RootEnvironmentProfile(
                manager = obj.getString("manager"),
                confirmedFamily = obj.optString("evidence").isNotBlank(),
                version = obj.optStringOrNull("version").orEmpty(),
                mount = obj.getString("mount"),
                susfs = obj.optBoolean("susfs"),
                apatch = obj.optBoolean("apatch"),
                details = buildList {
                    obj.optStringOrNull("package")?.let { add(it) }
                    obj.optJSONArray("candidates")?.toStringList()?.forEach { if (it !in this) add(it) }
                    obj.optJSONArray("apatch_files")?.toStringList()?.forEach { add("ap/$it") }
                    if (obj.optBoolean("lite")) add("APatch Lite")
                    if (obj.optBoolean("overlay")) add("OverlayFS")
                    for ((key, label) in listOf("zygisk" to "Zygisk", "denylist" to "DenyList")) {
                        if (!obj.isNull(key)) add("$label ${if (obj.getBoolean(key)) "✓" else "×"}")
                    }
                }.joinToString(" · "),
            )
        }.getOrDefault(RootEnvironmentProfile())
    }
}

data class DaemonStatus(
    val oem: OemProfile? = null,
    val rootProfile: RootEnvironmentProfile = RootEnvironmentProfile(),
    val offsetMode: String = "—",
    val supportsHotReload: Boolean = false,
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
    val oldCredQuad: String? = null,
    val newCredQuad: String? = null,
    val realCredUid: Int? = null,
    val credOverridden: Boolean = false,
    val tidRootOrigin: Boolean = false,
    val gid: Int? = null,
    val comm: String? = null,
    val suppressed: Boolean = false,
    val allowSource: String? = null,
    val matchedRule: String? = null,
    val suppressedRepeats: Long? = null,
    val selinuxEnforce: Int? = null,
    val capOld: String? = null,
    val capNew: String? = null,
    val targetPid: Int? = null,
    val auxPath: String? = null,
    val integrity: IntegrityViolation? = null,
    val proc: ProcSnapshot? = null,
    val rawJson: String,
    /** Stable record id written by the redesign daemon (`event_id`); null for legacy records. */
    val eventId: String? = null,
    /**
     * Stable list identity. Uses [eventId] when present, otherwise a content-derived fallback.
     * Never depends on list position, so prepending new events keeps expanded state intact.
     */
    val key: String = eventId ?: "$unixTsMs:${tid ?: pid ?: 0}:$event:${rawJson.hashCode()}",
) {
    val isEscalation: Boolean
        get() = event == "uid_escalation" || event == "commit_creds_escalation"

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
                val oldCredQuad = obj.optJSONObject("old_cred")?.formatCredQuad()
                val newCredQuad = obj.optJSONObject("new_cred")?.formatCredQuad()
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
                    oldCredQuad = oldCredQuad,
                    newCredQuad = newCredQuad,
                    realCredUid = obj.optIntOrNull("real_cred_uid"),
                    credOverridden = obj.optBoolean("cred_overridden", false),
                    tidRootOrigin = obj.optBoolean("tid_root_origin", false),
                    gid = obj.optIntOrNull("gid"),
                    comm = obj.optStringOrNull("comm"),
                    suppressed = obj.optBoolean("suppressed", false),
                    allowSource = obj.optStringOrNull("allow_source"),
                    matchedRule = obj.optStringOrNull("matched_rule"),
                    suppressedRepeats = obj.optLongOrNull("suppressed_repeats"),
                    selinuxEnforce = obj.optIntOrNull("selinux_enforce"),
                    capOld = obj.optStringOrNull("cap_old"),
                    capNew = obj.optStringOrNull("cap_new"),
                    targetPid = obj.optIntOrNull("target_pid"),
                    auxPath = obj.optStringOrNull("aux_path"),
                    integrity = integrity,
                    proc = proc,
                    rawJson = obj.toString(2),
                    eventId = obj.optStringOrNull("event_id"),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * Makes [EventRecord.key] unique within a list (oldest → newest order) by suffixing identical
 * legacy records with their occurrence index. Older occurrences keep their suffix when new lines
 * are appended, so keys stay stable across refreshes.
 */
fun List<EventRecord>.withUniqueKeys(): List<EventRecord> {
    val seen = HashMap<String, Int>(size)
    return map { ev ->
        val n = seen.merge(ev.key, 1, Int::plus) ?: 1
        if (n == 1) ev else ev.copy(key = "${ev.key}#$n")
    }
}

/** Number of top-level config keys that differ between two configs (used for "N 项未保存"). */
fun CredGuardConfig.changedKeyCount(other: CredGuardConfig): Int {
    val a = toJson()
    val b = other.toJson()
    val keys = buildSet {
        a.keys().forEach { add(it) }
        b.keys().forEach { add(it) }
    }
    return keys.count { k -> a.opt(k)?.toString() != b.opt(k)?.toString() }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key)

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONObject.formatCredQuad(): String? {
    if (!has("uid") || !has("euid") || !has("suid") || !has("fsuid")) return null
    return "r=${optInt("uid")} e=${optInt("euid")} s=${optInt("suid")} fs=${optInt("fsuid")}"
}

private fun JSONArray.toStringList(): List<String> = List(length()) { optString(it) }

private fun JSONArray.toIntList(): List<Int> = buildList(length()) {
    for (i in 0 until length()) {
        add(optInt(i))
    }
}
