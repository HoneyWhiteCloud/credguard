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
    fun configDefaultsKeepLiteralDaemonPathPatternsAndExplicitShellOnlyDelivery() {
        val config = CredGuardConfig.fromJson(JSONObject().put("notify_app_package", ""))
        assertEquals(listOf("/data/local/tmp/", "/dev/", "/sdcard/", "/storage/", "memfd:"), config.suspiciousExecPrefixes)
        assertEquals("", config.notifyAppPackage)
        assertEquals(config, CredGuardConfig.fromJson(config.toJson()))
    }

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
            watchCapAndSeccomp = false,
            watchAdbPersistence = false,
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
        assertTrue(def.watchCapAndSeccomp)
        assertTrue(def.watchAdbPersistence)

        val strict = applyPreset(def, PresetId.STRICT)
        assertEquals(PresetId.STRICT, inferPreset(strict))
        assertTrue(strict.watchSystemUid)
        assertTrue(strict.enhancedMode)
        assertTrue(strict.watchRawSysExit)
        assertTrue(strict.watchCapAndSeccomp)
        assertTrue(strict.watchAdbPersistence)

        val minimal = applyPreset(def, PresetId.MINIMAL)
        assertEquals(PresetId.MINIMAL, inferPreset(minimal))
        assertTrue(minimal.watchedSyscalls.isEmpty())
        assertFalse(minimal.enhancedMode)
        assertFalse(minimal.watchRawSysExit)
        assertTrue(minimal.watchCapAndSeccomp)
        assertTrue(minimal.watchAdbPersistence)
    }

    @Test
    fun eventRecordParsesP0EventsWithAuxFields() {
        val capLine = """{"unix_ts_ms":1797597940671,"severity":"critical","event":"cap_escalation","reason":"dangerous_cap_gained","pid":1234,"tid":1234,"old_uid":10450,"new_uid":10450,"cap_old":"0x0000000000000000","cap_new":"0x0000008000200000","comm":"exploit","suppressed":false}"""
        val capEv = EventRecord.fromJson(capLine)!!
        assertEquals("cap_escalation", capEv.event)
        assertEquals("dangerous_cap_gained", capEv.reason)
        assertEquals("0x0000000000000000", capEv.capOld)
        assertEquals("0x0000008000200000", capEv.capNew)

        val persistLine = """{"unix_ts_ms":1797597940672,"severity":"critical","event":"root_persistence_tamper","reason":"written","aux_path":"/data/adb/service.d/evil.sh","suppressed":false}"""
        val persistEv = EventRecord.fromJson(persistLine)!!
        assertEquals("root_persistence_tamper", persistEv.event)
        assertEquals("/data/adb/service.d/evil.sh", persistEv.auxPath)

        val grantLine = """{"unix_ts_ms":1797597940673,"severity":"warn","event":"root_grant_changed","reason":"ksu_allowlist","old_uid":10210,"new_uid":0,"comm":"com.termux","aux_path":"/data/adb/ksu/.allowlist","suppressed":false}"""
        val grantEv = EventRecord.fromJson(grantLine)!!
        assertEquals("warn", grantEv.severity)
        assertEquals("root_grant_changed", grantEv.event)
        assertEquals(10210, grantEv.oldUid)
        assertEquals("/data/adb/ksu/.allowlist", grantEv.auxPath)

        val modCfgLine = """{"unix_ts_ms":1797597940674,"severity":"info","event":"module_config_changed","reason":"modified","aux_path":"/data/adb/modules/zygisksu/module.prop","suppressed":false}"""
        val modCfgEv = EventRecord.fromJson(modCfgLine)!!
        assertEquals("info", modCfgEv.severity)
        assertEquals("module_config_changed", modCfgEv.event)
        assertEquals("modified", modCfgEv.reason)
        assertEquals("/data/adb/modules/zygisksu/module.prop", modCfgEv.auxPath)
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
