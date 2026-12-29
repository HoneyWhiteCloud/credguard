package com.credguard.app.data

import org.json.JSONObject

private val capabilities = ("CHOWN DAC_OVERRIDE DAC_READ_SEARCH FOWNER FSETID KILL SETGID SETUID SETPCAP " +
    "LINUX_IMMUTABLE NET_BIND_SERVICE NET_BROADCAST NET_ADMIN NET_RAW IPC_LOCK IPC_OWNER SYS_MODULE " +
    "SYS_RAWIO SYS_CHROOT SYS_PTRACE SYS_PACCT SYS_ADMIN SYS_BOOT SYS_NICE SYS_RESOURCE SYS_TIME " +
    "SYS_TTY_CONFIG MKNOD LEASE AUDIT_WRITE AUDIT_CONTROL SETFCAP MAC_OVERRIDE MAC_ADMIN SYSLOG " +
    "WAKE_ALARM BLOCK_SUSPEND AUDIT_READ PERFMON BPF CHECKPOINT_RESTORE").split(" ")

fun EventRecord.capabilityDelta(): String {
    val before = capOld?.removePrefix("0x")?.toULongOrNull(16) ?: return ""
    val after = capNew?.removePrefix("0x")?.toULongOrNull(16) ?: return ""
    return (0..63).mapNotNull { bit ->
        val mask = 1uL shl bit
        if ((before xor after) and mask == 0uL) null else
            (if (after and mask != 0uL) "+" else "−") + "CAP_" + (capabilities.getOrNull(bit) ?: bit.toString())
    }.joinToString(", ")
}

fun EventRecord.summary() = buildString {
    appendLine("[$severity] $event · $unixTsMs")
    appendLine("PID ${pid ?: "?"}/${tid ?: "?"} · ${proc?.parentComm ?: "?"} → ${comm ?: "?"}")
    appendLine("UID ${oldCredQuad ?: oldUid ?: "?"} → ${newCredQuad ?: newUid ?: "?"}")
    proc?.exe?.let { appendLine(it) }
    proc?.selinux?.let { appendLine("SELinux $it") }
    if (capOld != null) appendLine("cap_effective $capOld → $capNew ${capabilityDelta()}")
    reason?.let { appendLine(it) }
    auxPath?.let { appendLine(it) }
    matchedRule?.let { appendLine(it) }
    integrity?.let { appendLine(it.path) }
}.trim()

fun EventRecord.diagnosticFields() = runCatching {
    JSONObject(rawJson).optJSONObject("diag")?.toString(2)
}.getOrNull()
