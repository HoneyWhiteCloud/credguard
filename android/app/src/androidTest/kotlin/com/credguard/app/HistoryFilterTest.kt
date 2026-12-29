package com.credguard.app

import com.credguard.app.data.CredGuardRepository
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class HistoryFilterTest {
    private fun filter(input: List<String>, vararg allowed: Int): List<String> {
        // Exercise the exact awk expression over stdin. No shell, su, file paths or device logs.
        val awk = "/system/bin/awk"
        assumeTrue(File(awk).canExecute())
        val ids = CredGuardRepository.historyUidCsv(allowed.toSet())
        val proc = ProcessBuilder(awk, "-v", "ids=$ids", CredGuardRepository.historyFilter)
            .redirectErrorStream(true).start()
        proc.outputStream.bufferedWriter().use { sink -> input.forEach { sink.appendLine(it) } }
        val output = proc.inputStream.bufferedReader().use { it.readLines() }
        assertEquals(output.joinToString("\n"), 0, proc.waitFor())
        return output
    }

    @Test fun fullUidsAreProfileSpecificWhileAppIdsApplyAcrossUsers() {
        val rows = listOf(10123, 110123, 210123, 10124).map { """{"old_uid":$it}""" }
        assertEquals(listOf(rows[0], rows[2], rows[3]), filter(rows, 110123))
        assertEquals(listOf(rows[3]), filter(rows, 10123))
        assertEquals(rows, filter(rows))
    }

    @Test fun onlyPidOneMatchesTheSystemParentRule() {
        val rows = listOf(1, 10, 123).map {
            """{"event":"uid_escalation","old_uid":10123,"new_uid":0,"ppid":$it,"exe":"/system/bin/example","selinux":"u:r:init:s0"}"""
        }
        assertEquals(rows.drop(1), filter(rows))
    }

    @Test fun keepUnverifiedOrApplicationContextsEvenWhenTheParentIsInit() {
        val prefix = """{"event":"uid_escalation","old_uid":10123,"new_uid":0,"ppid":1,"exe":"/system/bin/example""""
        val rows = listOf(
            "$prefix}",
            """$prefix,"selinux":null}""",
            """$prefix,"selinux":"unknown"}""",
            """$prefix,"selinux":"u:r:untrusted_app:s0"}""",
            """$prefix,"parent_selinux":"u:r:init:s0"}""",
        )
        assertEquals(rows, filter(rows))
    }
}
