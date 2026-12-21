package com.credguard.app

import com.credguard.app.data.AutoAllowEntry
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
            autoAllowSelfAndManagers = true,
            autoAllowRootGrantedApps = false,
            enhancedMode = true,
            language = "zh-TW",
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
        assertFalse(def.enhancedMode)
        assertFalse(def.watchRawSysExit)
        assertEquals(0L, def.selinuxPollSecs)
        assertTrue(def.autoAllowSelfAndManagers)
        assertTrue(def.autoAllowRootGrantedApps)

        val strict = applyPreset(def, PresetId.STRICT)
        assertEquals(PresetId.STRICT, inferPreset(strict))
        assertTrue(strict.watchSystemUid)
        assertTrue(strict.enhancedMode)
        assertTrue(strict.watchRawSysExit)

        val minimal = applyPreset(def, PresetId.MINIMAL)
        assertEquals(PresetId.MINIMAL, inferPreset(minimal))
        assertTrue(minimal.watchedSyscalls.isEmpty())
        assertFalse(minimal.enhancedMode)
        assertFalse(minimal.watchRawSysExit)
    }

    @Test
    fun eventRecordParsesRealBackendLineAndAllowSource() {
        val line = """{"unix_ts_ms":1797597940671,"ktime_ns":101943911834,"severity":"info","event":"commit_creds_escalation","pid":22348,"tid":22348,"old_uid":10444,"new_uid":0,"gid":0,"comm":"bakasu","suppressed":true,"allow_source":"dynamic_manager","proc":{"cmdline":"org.bakasu.bakasu","exe":"/system/bin/app_process64","ppid":1,"selinux":"u:r:untrusted_app:s0","parent_comm":"zygote64"}}"""
        val ev = EventRecord.fromJson(line)
        assertNotNull(ev)
        ev!!
        assertEquals("info", ev.severity)
        assertEquals("commit_creds_escalation", ev.event)
        assertNull(ev.reason)
        assertTrue(ev.suppressed)
        assertEquals("dynamic_manager", ev.allowSource)
    }

    @Test
    fun parsesAutoAllowJsonArray() {
        val json = """[{"app_id":10361,"package":"com.credguard.app","source":"self_app"},{"app_id":10444,"package":"com.disguised.mgr","source":"dynamic_manager"}]"""
        val list = AutoAllowEntry.fromJsonArray(json)
        assertEquals(2, list.size)
        assertEquals(10361, list[0].appId)
        assertEquals("self_app", list[0].source)
        assertEquals("dynamic_manager", list[1].source)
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
            "Privilege escalation",
            NotificationHelper.cleanNotificationTitle("CredGuard Critical: Privilege escalation"),
        )
        assertEquals(
            "SELinux 状态异常",
            NotificationHelper.cleanNotificationTitle("CredGuard: SELinux 状态异常"),
        )
        assertEquals(
            "Security Event",
            NotificationHelper.cleanNotificationTitle("CredGuard 高危告警: "),
        )
    }
}
