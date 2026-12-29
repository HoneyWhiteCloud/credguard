package com.credguard.app

import com.credguard.app.data.*
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.SaveAction
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReloadTest {
    @Test fun saveActionReflectsDaemonAndDraft() {
        val stopped = CredGuardUiState(draftConfig = CredGuardConfig(enhancedMode = true))
        assertEquals(SaveAction.SAVE, stopped.saveAction)
        val running = stopped.copy(status = stopped.status.copy(running = true, supportsHotReload = true))
        assertEquals(SaveAction.REATTACH, running.saveAction)
        val policyOnly = running.copy(draftConfig = running.savedConfig.copy(language = "en"))
        assertEquals(SaveAction.HOT_RELOAD, policyOnly.saveAction)
        val legacy = policyOnly.copy(status = running.status.copy(supportsHotReload = false))
        assertEquals(SaveAction.REATTACH, legacy.saveAction)
    }

    @Test fun oldModulesMaySaveCommonSettingsButCannotSilentlyIgnoreNewToggles() {
        val legacy = JSONObject().put("language", "auto")
        val common = CredGuardConfig(language = "en")
        assertTrue(CredGuardRepository.supportsPolicy(common, legacy))
        assertFalse(CredGuardRepository.supportsPolicy(common.copy(watchUidEscalation = false), legacy))
        assertFalse(CredGuardRepository.supportsPolicy(common.copy(suppressionEnabled = false), legacy))
        val both = common.copy(watchUidEscalation = false, suppressionEnabled = false)
        assertTrue(CredGuardRepository.supportsPolicy(both, common.toJson()))
    }

    @Test fun reloadDecision() {
        val a = CredGuardConfig()
        assertFalse(a.copy(language = "en", watchAdbPersistence = false,
            watchedSyscalls = a.watchedSyscalls.reversed(), notifyEnabled = false).requiresReattach(a))
        assertTrue(a.copy(enhancedMode = true).requiresReattach(a))
        assertTrue(a.copy(emitUidRestoration = false).requiresReattach(a))
        assertTrue(a.copy(watchKtls = false).requiresReattach(a))
    }
}
