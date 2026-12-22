package com.credguard.app

import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.EventRecord
import com.credguard.app.data.changedKeyCount
import com.credguard.app.data.withUniqueKeys
import com.credguard.app.ui.validate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedesignModelsTest {
    private fun line(ts: Long, extra: String = "") =
        """{"unix_ts_ms":$ts,"severity":"critical","event":"uid_escalation","pid":1,"suppressed":false$extra}"""

    @Test
    fun eventIdIsUsedAsKey() {
        val ev = EventRecord.fromJson(line(1, ""","event_id":"18f-1""""))!!
        assertEquals("18f-1", ev.eventId)
        assertEquals("18f-1", ev.key)
    }

    @Test
    fun legacyKeysArePositionIndependentAndUnique() {
        val a = EventRecord.fromJson(line(1))!!
        val dup = EventRecord.fromJson(line(1))!!
        val b = EventRecord.fromJson(line(2))!!
        assertNull(a.eventId)

        val first = listOf(a, dup).withUniqueKeys()
        assertNotEquals(first[0].key, first[1].key)

        // Appending a newer event must not change keys of existing ones.
        val second = listOf(a, dup, b).withUniqueKeys()
        assertEquals(first[0].key, second[0].key)
        assertEquals(first[1].key, second[1].key)
    }

    @Test
    fun keySurvivesReconciliationCopy() {
        val ev = EventRecord.fromJson(line(5))!!
        assertEquals(ev.key, ev.copy(severity = "info", suppressed = true).key)
    }

    @Test
    fun changedKeyCountCountsTopLevelDifferences() {
        val base = CredGuardConfig()
        assertEquals(0, base.changedKeyCount(base))
        val edited = base.copy(uidMin = 1_000, notifyEnabled = false, allowedEscalationUids = listOf(10_123))
        assertEquals(3, edited.changedKeyCount(base))
    }

    @Test
    fun validationFlagsUidRangeAndRelativePaths() {
        assertTrue(CredGuardConfig().validate().isEmpty())
        assertEquals(1, CredGuardConfig(uidMin = 50_000, uidMax = 10_000).validate().size)
        assertEquals(1, CredGuardConfig(integrityFiles = listOf("system/bin/sh")).validate().size)
        // Default suspicious prefixes include the non-path "memfd:" and must stay valid.
        assertTrue(CredGuardConfig().suspiciousExecPrefixes.any { !it.startsWith("/") })
        assertTrue(CredGuardConfig().validate().isEmpty())
    }
}
