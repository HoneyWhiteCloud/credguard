package com.credguard.app

import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.EventRecord
import com.credguard.app.data.PresetId
import com.credguard.app.data.applyPreset
import com.credguard.app.data.inferPreset
import com.credguard.app.notify.NotificationHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsAndPresetsTest {
    @Test
    fun configJsonRoundtripPreservesFields() {
        val original = CredGuardConfig(
            watchShellUid = false,
            watchSystemUid = true,
            uidMin = 1_000,
            uidMax = 50_000,
            targetUidMax = 0,
            notifyAppPackage = "com.credguard.app",
            notifyFallbackShell = false,
            notifyMinSeverity = "info",
            allowedEscalationUids = listOf(10361, 10368),
            allowedSyscallComms = mapOf("ktls" to listOf("curl")),
        )
        val decoded = CredGuardConfig.fromJson(JSONObject(original.toJson().toString()))
        assertEquals(original, decoded)
    }

    @Test
    fun presetsApplyAndInferCorrectly() {
        val def = CredGuardConfig()
        assertEquals(PresetId.BALANCED, inferPreset(def))

        val strict = applyPreset(def, PresetId.STRICT)
        assertEquals(PresetId.STRICT, inferPreset(strict))
        assertTrue(strict.watchSystemUid)

        val minimal = applyPreset(def, PresetId.MINIMAL)
        assertEquals(PresetId.MINIMAL, inferPreset(minimal))
        assertTrue(minimal.watchedSyscalls.isEmpty())
    }

    @Test
    fun eventRecordParsesRealBackendLine() {
        val line = """{"unix_ts_ms":1797597940671,"ktime_ns":101943911834,"severity":"critical","event":"module_load","pid":22348,"tid":22348,"old_uid":0,"new_uid":0,"gid":0,"comm":"insmod","suppressed":false,"proc":{"cmdline":"/vendor/bin/insmod /vendor/lib64/lib.so","exe":"/vendor/bin/toybox_vendor","ppid":1,"selinux":"u:r:vendor_modprobe:s0","parent_comm":"init","notable_fds":["/vendor/lib64/lib.so"]}}"""
        val ev = EventRecord.fromJson(line)
        assertNotNull(ev)
        ev!!
        assertEquals("critical", ev.severity)
        assertEquals("module_load", ev.event)
        assertNull(ev.reason)
        assertFalse(ev.suppressed)
        assertEquals("/vendor/lib64/lib.so", ev.proc?.notableFds?.firstOrNull())
    }

    @Test
    fun notificationTitleStripsRedundantPrefixes() {
        assertEquals(
            "内核模块加载",
            NotificationHelper.cleanNotificationTitle("CredGuard 高危告警: 内核模块加载"),
        )
        assertEquals(
            "ptrace",
            NotificationHelper.cleanNotificationTitle("CredGuard 事件: ptrace"),
        )
        assertEquals(
            "SELinux 状态异常",
            NotificationHelper.cleanNotificationTitle("CredGuard: SELinux 状态异常"),
        )
        assertEquals(
            "自定义告警标题",
            NotificationHelper.cleanNotificationTitle("自定义告警标题"),
        )
        assertEquals(
            "安全事件",
            NotificationHelper.cleanNotificationTitle("CredGuard 高危告警: "),
        )
    }
}
