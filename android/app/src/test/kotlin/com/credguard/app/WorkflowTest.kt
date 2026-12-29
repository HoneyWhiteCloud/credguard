package com.credguard.app

import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.MainTab
import com.credguard.app.data.PresetId
import com.credguard.app.data.applyPreset
import com.credguard.app.ui.ConfirmRequest
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.LogSourceTab
import com.credguard.app.ui.allowsEscalationUid
import com.credguard.app.ui.hasInvalidPresetInput
import com.credguard.app.ui.openEventList
import com.credguard.app.ui.validate
import com.credguard.app.ui.withPreset
import com.credguard.app.ui.withSavedDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowTest {
    @Test
    fun fullUidOnlyAllowsOneProfileWhereasAppIdMatchesAcrossProfiles() {
        val profile = setOf(110_123)
        assertTrue(profile.allowsEscalationUid(110_123))
        assertFalse(profile.allowsEscalationUid(10_123))
        assertFalse(profile.allowsEscalationUid(210_123))
        assertTrue(setOf(10_123).allowsEscalationUid(210_123))
    }

    @Test
    fun notificationPackageUsesDaemonCharacterRulesAndAcceptsAnEmptyTarget() {
        fun rejects(value: String) = CredGuardConfig(notifyAppPackage = value)
            .validate().any { it.messageRes == R.string.cfg_invalid_package }
        assertFalse(rejects(""))
        assertFalse(rejects(" org.example.app_1 "))
        assertTrue(rejects("org.example.my app"))
        assertTrue(rejects("应用名"))
    }

    @Test
    fun reapplyingPresetRepairsOnlyTheEditorsItControls() {
        val balanced = applyPreset(CredGuardConfig(), PresetId.BALANCED)
        val otherFields = mapOf(R.string.input_notify_cooldown to "", R.string.input_max_log_mb to "-")
        val state = CredGuardUiState(
            draftConfig = balanced,
            invalidNumbers = otherFields + mapOf(R.string.input_uid_min to "", R.string.cfg_selinux_poll to "-"),
        )
        assertTrue(state.hasInvalidPresetInput)
        val result = state.withPreset(PresetId.BALANCED)
        assertFalse(result.hasInvalidPresetInput)
        assertEquals(otherFields, result.invalidNumbers)
        assertEquals(balanced, result.draftConfig)
    }

    @Test
    fun notificationReplacesFiltersAndPendingActionsButPreservesUnsavedInput() {
        val state = CredGuardUiState(
            logSource = LogSourceTab.DAEMON,
            showSettings = true,
            confirm = ConfirmRequest.StopDaemon,
            eventFilter = EventFilter.CRITICAL,
            hideSuppressed = true,
            searchQuery = "old filter",
            draftConfig = CredGuardConfig(uidMin = 12345),
            invalidNumbers = mapOf(R.string.input_uid_max to ""),
        )
        val opened = state.openEventList("event-5")
        assertEquals(MainTab.LOGS, opened.selectedTab)
        assertEquals(LogSourceTab.EVENTS, opened.logSource)
        assertEquals(EventFilter.ALL, opened.eventFilter)
        assertFalse(opened.hideSuppressed)
        assertEquals("", opened.searchQuery)
        assertEquals("event-5", opened.focusEventKey)
        assertNull(opened.openEventList(" ").focusEventKey)
        assertNull(opened.confirm)
        assertFalse(opened.showSettings)
        assertFalse(opened.showSplash)
        assertEquals(state.draftConfig, opened.draftConfig)
        assertEquals(state.invalidNumbers, opened.invalidNumbers)
    }

    @Test
    fun saveAndExitOnlyClosesIfNoNewEditsArrivedWhileSaving() {
        val submitted = CredGuardConfig(uidMin = 12345)
        val saved = submitted.copy(uidMin = 12346)
        val state = CredGuardUiState(draftConfig = submitted)
        val success = state.withSavedDraft(submitted, saved, exitOnSuccess = true)
        assertTrue(success.exitAfterSave)
        assertFalse(success.hasEdits)
        assertEquals(saved, success.draftConfig)
        val newer = state.copy(draftConfig = submitted.copy(uidMin = 12347))
        val updated = newer.withSavedDraft(submitted, saved, exitOnSuccess = true)
        assertEquals(saved, updated.savedConfig)
        assertEquals(newer.draftConfig, updated.draftConfig)
        assertFalse(updated.exitAfterSave)
        val invalid = state.copy(invalidNumbers = mapOf(R.string.input_uid_min to ""))
            .withSavedDraft(submitted, saved, exitOnSuccess = true)
        assertFalse(invalid.exitAfterSave)
        assertTrue(invalid.hasEdits)
    }
}
