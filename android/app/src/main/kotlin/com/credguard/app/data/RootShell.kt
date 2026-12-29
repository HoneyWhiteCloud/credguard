package com.credguard.app.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedReader
import java.io.IOException
import java.util.UUID

data class ExecResult(val exitCode: Int, val stdout: String, val stderr: String)

/** Only one frame can own stdin. Never replay a failed write, even after a broken pipe. */
internal class ShellSession(private val start: () -> Process) {
    private val mutex = Mutex()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: Connection? = null
    @Volatile private var background = false
    private var reap: Job? = null

    private class Connection(val process: Process) {
        val input = process.outputStream.bufferedWriter()
        val stdout = process.inputStream.bufferedReader()
        val stderr = process.errorStream.bufferedReader()
        var initialized = false
    }

    fun setBackground(value: Boolean) {
        background = value
        io.launch { mutex.withLock { scheduleClose() } }
    }

    private fun scheduleClose() {
        reap?.cancel()
        if (background && session != null) reap = io.launch {
            delay(30_000)
            mutex.withLock { if (background) closeLocked() }
        }
    }

    private fun closeLocked() {
        val old = session ?: return
        session = null
        io.launch { old.process.destroyForcibly() }
    }

    private fun readFrame(reader: BufferedReader, marker: String): Pair<String, Int> {
        val output = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: throw IOException("su closed before completing the command")
            if (line.startsWith(marker)) {
                val status = line.removePrefix(marker).toIntOrNull() ?: throw IOException("Invalid shell frame")
                if (output.isNotEmpty()) output.setLength(output.length - 1)
                return output.toString() to status
            }
            output.appendLine(line)
        }
    }

    suspend fun execute(script: String, timeoutMs: Long): ExecResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            reap?.cancel()
            try {
                val conn = session?.takeIf { it.process.isAlive } ?: Connection(start()).also { session = it }
                val id = UUID.randomUUID().toString().replace("-", "")
                val marker = "__CG_EOF_$id:"
                // Readers run outside the caller job. A pipe retained by a child cannot delay timeout.
                val out = io.async { readFrame(conn.stdout, marker) }
                val err = io.async { readFrame(conn.stderr, marker) }
                val sent = io.async {
                    with(conn.input) {
                        if (!conn.initialized) {
                            appendLine("export PATH=/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk:\$PATH")
                            appendLine("umask 077")
                            conn.initialized = true
                        }
                        // Isolate set -e, exit, variable assignments, stdin and traps.
                        appendLine("if [ -x /system/bin/timeout ]; then cg_run() { /system/bin/timeout -s KILL ${(timeoutMs + 999) / 1000} sh; }; else cg_run() { sh; }; fi")
                        appendLine("cg_run <<'CG_$id'")
                        appendLine(script)
                        appendLine("CG_$id")
                        appendLine("cg_rc=\$?")
                        appendLine("printf '\\n$marker%d\\n' \"\$cg_rc\"")
                        appendLine("printf '\\n$marker%d\\n' \"\$cg_rc\" >&2")
                        flush()
                    }
                }
                val result = withTimeoutOrNull(timeoutMs) {
                    sent.await()
                    val (stdout, code) = out.await()
                    val (stderr, other) = err.await()
                    if (code != other) throw IOException("Shell frame mismatch")
                    ExecResult(code, stdout, stderr)
                } ?: ExecResult(124, "", "su command timed out after ${timeoutMs}ms")
                if (result.exitCode == 124 || result.exitCode == 137) {
                    closeLocked()
                    result.copy(exitCode = 124)
                } else result
            } catch (e: IOException) {
                val code = if (session == null) 127 else 126
                closeLocked()
                ExecResult(code, "", e.message.orEmpty())
            } catch (e: SecurityException) {
                closeLocked()
                ExecResult(126, "", e.message.orEmpty())
            } catch (e: CancellationException) {
                closeLocked()
                throw e
            } finally {
                scheduleClose()
            }
        }
    }
}

object RootShell {
    private val shell = ShellSession { ProcessBuilder("su", "-c", "sh").start() }
    suspend fun exec(script: String, timeoutMs: Long = 6_000L) = shell.execute(script, timeoutMs)
    fun setBackground(value: Boolean) = shell.setBackground(value)

    suspend fun hasRoot(): Boolean = checkRoot(timeoutMs = 4_000L) == RootCheck.GRANTED

    /**
     * Root probe with a timeout long enough for the user to answer the root manager's
     * first-time grant dialog (Magisk / KernelSU / APatch typically wait 10–20s), and a
     * classified result so the UI can tell "denied" apart from "still waiting / timed out".
     */
    suspend fun checkRoot(timeoutMs: Long = FIRST_GRANT_TIMEOUT_MS): RootCheck {
        val res = exec("id -u", timeoutMs = timeoutMs)
        return when {
            res.exitCode == 0 && res.stdout.trim() == "0" -> RootCheck.GRANTED
            res.exitCode == 124 -> RootCheck.TIMEOUT
            res.exitCode == 127 -> RootCheck.UNAVAILABLE
            else -> RootCheck.DENIED
        }
    }

    const val FIRST_GRANT_TIMEOUT_MS = 30_000L
}

enum class RootCheck { GRANTED, DENIED, TIMEOUT, UNAVAILABLE }
