package com.credguard.app

import com.credguard.app.data.*
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.designsystem.*
import com.credguard.app.util.AppUiPreferences
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupAndDraftTest {
    @Test fun expertDraftIsStable() {
        val config = CredGuardConfig(uidMin = 9001, enhancedMode = true, integrityPollSecs = 134,
            suppressionEnabled = false, suppressionRulesRawJson = """[{"name":"custom"}]""")
        var state = CredGuardUiState(draftConfig = config)
        repeat(3) {
            for (expert in listOf(true, false)) {
                val prefs = AppUiPreferences(appearance = ThemeTraits(expertMode = expert))
                state = state.copy(appPrefs = prefs).selectVisibleTab(MainTab.POLICY)
                assertEquals(if (expert) MainTab.POLICY else MainTab.SCOPE, state.selectedTab)
                assertEquals(config, state.draftConfig)
            }
        }
        assertEquals(config, CredGuardConfig.fromJson(config.toJson()))
    }

    @Test fun disablingExpertModeLeavesPolicyWithoutDroppingInputs() {
        val state = CredGuardUiState(
            appPrefs = AppUiPreferences(appearance = ThemeTraits(expertMode = true)),
            selectedTab = MainTab.POLICY,
            draftConfig = CredGuardConfig(watchSystemUid = true),
            invalidNumbers = mapOf(R.string.input_uid_min to ""),
        )
        val hidden = state.withPreferences(AppUiPreferences())
        assertEquals(MainTab.SCOPE, hidden.selectedTab)
        assertEquals(state.invalidNumbers, hidden.invalidNumbers)
        assertEquals(state.draftConfig, hidden.draftConfig)
        assertEquals(MainTab.SCOPE, hidden.withPreferences(state.appPrefs).selectedTab)
    }

    @Test fun mergeIsIdempotent() {
        val base = CredGuardConfig(allowedEscalationUids = listOf(10001),
            allowedSyscallComms = mapOf("bpf" to listOf("a")), integrityPollSecs = 72)
        val other = CredGuardConfig(allowedEscalationUids = listOf(10002, 10001),
            allowedSyscallComms = mapOf("bpf" to listOf("b"), "ktls" to listOf("c")))
        val merged = base.mergeAllowlists(other)
        assertEquals(merged, merged.mergeAllowlists(other))
        assertEquals(listOf(10001, 10002), merged.allowedEscalationUids)
        assertEquals(72L, merged.integrityPollSecs)
        assertEquals(listOf("a", "b"), merged.allowedSyscallComms["bpf"])
        assertEquals(listOf("c"), merged.allowedSyscallComms["ktls"])
    }

    @Test fun mergingAWorkProfileDoesNotExpandTheUidOrReplacePolicy() {
        val draft = CredGuardConfig(watchUidEscalation = false, suppressionEnabled = false)
        val incoming = CredGuardConfig(allowedEscalationUids = listOf(110_123))
        val merged = draft.mergeAllowlists(incoming)
        assertEquals(draft.copy(allowedEscalationUids = listOf(110_123)), merged)
        assertEquals(merged, CredGuardConfig.fromJson(merged.toJson()))
        assertNull(inferPreset(merged))
    }

    @Test fun backupRoundTripAndRejectGarbage() {
        val backup = ConfigBackup("uid_min=4000\n".toByteArray(), ThemeTraits(UiStyle.MORPHE_GLASS))
        val stream = ByteArrayOutputStream()
        backup.write(stream)
        val read = ConfigBackup.read(stream.toByteArray().inputStream())
        assertEquals(backup.appearance, read.appearance)
        assertArrayEquals(backup.toml, read.toml)
        assertTrue(runCatching { ConfigBackup.read("bad".byteInputStream()) }.isFailure)
    }

    @Test fun rejectUnexpectedEntriesAndOversizedUncompressedConfig() {
        fun archive(config: ByteArray, unexpected: Boolean): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("config.toml"))
                zip.write(config)
                zip.putNextEntry(ZipEntry("appearance.json"))
                zip.write(ThemeTraits().json().toString().toByteArray())
                if (unexpected) zip.putNextEntry(ZipEntry("../unexpected"))
            }
            return out.toByteArray()
        }

        val extra = archive("uid_min=3000".toByteArray(), true)
        val large = archive(ByteArray(256 * 1024 + 1), false)
        assertThrows(IllegalArgumentException::class.java) { ConfigBackup.read(extra.inputStream()) }
        assertThrows(IllegalArgumentException::class.java) { ConfigBackup.read(large.inputStream()) }
    }

    @Test fun decodeCapabilityBits() {
        val record = EventRecord(1, severity = "critical", event = "cap_escalation",
            capOld = "0x1", capNew = "0x8000200000", rawJson = "{}")
        assertEquals("−CAP_CHOWN, +CAP_SYS_ADMIN, +CAP_BPF", record.capabilityDelta())
    }
}
