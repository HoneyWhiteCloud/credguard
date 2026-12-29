package com.credguard.app

import com.credguard.app.data.ALL_SYSCALLS
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.InstalledAppItem
import com.credguard.app.data.PresetId
import com.credguard.app.data.applyPreset
import com.credguard.app.data.inferPreset
import com.credguard.app.ui.screens.applyUidChanges
import com.credguard.app.ui.screens.filterPickerApps
import com.credguard.app.ui.screens.restoreRule
import com.credguard.app.ui.screens.toggleOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigInteractionTest {
    @Test
    fun activeProfileNeverOverwritesAnEditedSetting() {
        for (id in PresetId.entries) {
            val profile = applyPreset(CredGuardConfig(), id)
            assertEquals(id, inferPreset(profile.copy(notifyEnabled = false, allowedEscalationUids = listOf(10001))))
            assertNull(inferPreset(profile.copy(watchModuleLoad = false)))
            assertNull(inferPreset(profile.copy(rateLimitSecs = 71)))
            assertNull(inferPreset(profile.copy(targetUidMax = 70)))
        }
        assertNull(inferPreset(CredGuardConfig(watchedSyscalls = ALL_SYSCALLS.drop(1) + "new_syscall")))
    }

    @Test
    fun togglingBackRestoresSavedOrderAndKeepsUnknownEventTypes() {
        val saved = listOf("module_load", "future_event", "privileged_exec")
        val edited = toggleOption(saved, "module_load", saved)
        assertEquals(listOf("future_event", "privileged_exec"), edited)
        assertEquals(saved, toggleOption(edited, "module_load", saved))
        assertEquals(emptyList<String>(), toggleOption(listOf("ktls_attach"), "ktls_attach", saved))
    }

    @Test
    fun undoRestoresOrderWithoutLosingLaterEdits() {
        val before = listOf(1, 2, 3)
        assertEquals(before, restoreRule(before, listOf(1, 3), 2))
        assertEquals(listOf(1, 3, 4, 2), restoreRule(before, listOf(1, 3, 4), 2))
        assertEquals(before, restoreRule(before, before, 2))
    }

    @Test
    fun pickerOnlyChangesTheRequestedUids() {
        val current = listOf(2000, 112345, 10001, 10002)
        assertEquals(current, applyUidChanges(current, emptySet()))
        assertEquals(listOf(2000, 112345, 10002, 10003), applyUidChanges(current, setOf(10001, 10003)))
        assertEquals(listOf(2000, 112345, 10001, 10002), current)
    }

    @Test
    fun hiddenSystemAppsStayReviewableIfSelectedOrEdited() {
        val regular = InstalledAppItem(10001, "Example", "com.example.app", false)
        val system = InstalledAppItem(10002, "Service", "com.example.agent", true)
        val apps = listOf(regular, system)
        assertEquals(listOf(regular), filterPickerApps(apps, "", false, emptySet()))
        assertEquals(apps, filterPickerApps(apps, "", false, setOf(system.uid)))
        assertEquals(listOf(system), filterPickerApps(apps, " AGENT ", true, emptySet()))
        assertEquals(listOf(system), filterPickerApps(apps, "10002", false, setOf(system.uid)))
        assertEquals(listOf(regular), filterPickerApps(apps, "EXAMPLE", false, emptySet()))
    }
}
