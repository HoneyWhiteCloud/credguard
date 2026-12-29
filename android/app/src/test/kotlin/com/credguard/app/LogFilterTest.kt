package com.credguard.app

import com.credguard.app.data.CredGuardRepository
import com.credguard.app.data.EventRecord
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.MAX_CLIPBOARD_CHARS
import com.credguard.app.ui.appLogQuery
import com.credguard.app.ui.clipboardTextOrNull
import com.credguard.app.ui.filteredLogEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class LogFilterTest {
    private val critical = EventRecord(
        unixTsMs = 5, event = "uid_escalation", severity = "critical",
        oldUid = 10123, rawJson = """{"old_uid":10123,"comm":"worker"}""",
    )
    private val warning = critical.copy(
        unixTsMs = 4, severity = "warn", oldUid = 110123,
        rawJson = """{"old_uid":110123,"pid":10123}""",
    )
    private val system = critical.copy(unixTsMs = 3, severity = "info", oldUid = null, rawJson = "{}")
    private val allowed = critical.copy(unixTsMs = 2, suppressed = true, severity = "info")
    private val app = ResolvedAppInfo(10123, "Example", "org.sample.android", false)
    private val state = CredGuardUiState(
        events = listOf(critical, warning, system, allowed),
        resolvedApps = mapOf(10123 to app, 110123 to app.copy(uid = 110123)),
    )

    @Test
    fun searchByLocalizedNameAndRawCodePreservesSeverityAndOriginalJson() {
        val record = critical.copy(rawJson = """{"event":"uid_escalation","old_uid":10123}""")
        val data = state.copy(events = listOf(record, warning), eventFilter = EventFilter.CRITICAL)
        val labels = mapOf(record.event to "UID 提权")
        for (term in listOf("提权", "uid_escalation")) {
            val filtered = data.copy(searchQuery = term).filteredLogEvents(labels)
            assertEquals(listOf(record), filtered)
            assertEquals(record.rawJson, filtered.clipboardTextOrNull())
        }
    }

    @Test
    fun clipboardChecksSeparatorsAndRejectsOverLimitSelectionsWithoutTruncation() {
        val first = critical.copy(rawJson = "x".repeat(MAX_CLIPBOARD_CHARS - 3))
        assertEquals(first.rawJson + "\n{}", listOf(first, system).clipboardTextOrNull())
        assertNull(listOf(first, system, warning).clipboardTextOrNull())
    }

    @Test
    fun jsonlExportCountsUtf8BytesAndKeepsSelectionOrderAndFinalLineFeed() {
        val out = ByteArrayOutputStream()
        assertEquals(0L, CredGuardRepository.writeFilteredEventsJsonl(emptyList(), out))
        val events = listOf(critical.copy(rawJson = """{ "comm": "终端" }"""), system)
        val expected = "{\"comm\":\"终端\"}\n{}\n"
        assertEquals(expected.toByteArray().size.toLong(), CredGuardRepository.writeFilteredEventsJsonl(events, out))
        assertEquals(expected, out.toString("UTF-8"))
    }

    @Test
    fun cleanupKeepsSecondaryUidsDistinctAndExcludesSystemIds() {
        assertEquals("110123,210123,10000", CredGuardRepository.historyUidCsv(
            linkedSetOf(110123, 210123, 10000, 9999, 100000, 101000, -1),
        ))
    }

    @Test
    fun byAppMatchesExactSourceUidAcrossProfilesAndMissingUids() {
        assertEquals(listOf(critical, allowed), state.copy(searchQuery = appLogQuery(10123)).filteredLogEvents())
        assertEquals(listOf(warning), state.copy(searchQuery = " UID:110123 ").filteredLogEvents())
        assertEquals(listOf(system), state.copy(searchQuery = appLogQuery(-1)).filteredLogEvents())
    }

    @Test
    fun infoIncludesWarningsButNeverAllowedRecords() {
        assertEquals(listOf(warning, system), state.copy(eventFilter = EventFilter.INFO).filteredLogEvents())
        assertEquals(listOf(allowed), state.copy(eventFilter = EventFilter.SUPPRESSED).filteredLogEvents())
        assertEquals(listOf(critical), state.copy(eventFilter = EventFilter.CRITICAL).filteredLogEvents())
    }

    @Test
    fun freeTextMatchesLabelsPackagesAndJsonWithOtherFilters() {
        val visible = state.copy(hideSuppressed = true)
        assertEquals(listOf(critical, warning), visible.copy(searchQuery = " EXAMPLE ").filteredLogEvents())
        assertEquals(listOf(critical, warning), visible.copy(searchQuery = "org.Sample").filteredLogEvents())
        assertEquals(listOf(critical), visible.copy(searchQuery = "Worker").filteredLogEvents())
        assertEquals(listOf(critical), visible.copy(searchQuery = appLogQuery(10123)).filteredLogEvents())
    }
}
