package com.credguard.app

import com.credguard.app.data.ShellSession
import com.credguard.app.data.ExecResult
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ShellSessionTest {
    @Test fun commandsAreFramedAndTimeoutRebuilds() = runBlocking {
        val windows = File("C:/Program Files/Git/bin/sh.exe")
        val processes = AtomicInteger()
        val shell = ShellSession {
            processes.incrementAndGet()
            val bin = if (windows.isFile) windows.absolutePath else "/bin/sh"
            if (windows.isFile) ProcessBuilder(bin, "-c", "export PATH=/usr/bin:/bin; exec /usr/bin/sh").start()
            else ProcessBuilder(bin).start()
        }
        val result = shell.execute("printf 'one\\ntwo'; printf error >&2; exit 7", 5000)
        assertEquals(ExecResult(7, "one\ntwo", "error"), result)
        assertEquals(1, shell.execute("set -e; false; echo wrong", 5000).exitCode)
        val outputs = (1..6).map { i -> async { shell.execute("echo $i", 5000).stdout } }.awaitAll()
        assertEquals((1..6).map { "$it\n" }, outputs)
        assertEquals(1, processes.get())
        assertEquals(124, shell.execute("sleep 2", 180).exitCode)
        assertEquals("ok", shell.execute("printf ok", 5000).stdout)
        assertEquals(2, processes.get())
        shell.setBackground(true)
    }
}
