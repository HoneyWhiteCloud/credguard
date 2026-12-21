package com.credguard.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

object RootShell {
    suspend fun exec(script: String, timeoutMs: Long = 6_000L): ExecResult = withContext(Dispatchers.IO) {
        try {
            val process = ProcessBuilder("su", "-c", "sh")
                .redirectErrorStream(false)
                .start()

            coroutineScope {
                val outJob = async(Dispatchers.IO) {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
                val errJob = async(Dispatchers.IO) {
                    process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }

                try {
                    process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(script)
                        writer.write("\nexit\n")
                        writer.flush()
                    }
                } catch (_: IOException) {
                    // Process may have exited before finishing stdin write (e.g. denied su)
                }

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    val stdout = outJob.await()
                    return@coroutineScope ExecResult(
                        exitCode = 124,
                        stdout = stdout,
                        stderr = "su command timed out after ${timeoutMs}ms",
                    )
                }

                val stdout = outJob.await()
                val stderr = errJob.await()
                ExecResult(process.exitValue(), stdout, stderr)
            }
        } catch (e: IOException) {
            ExecResult(127, "", e.message ?: "su binary not available")
        } catch (e: SecurityException) {
            ExecResult(126, "", e.message ?: "root execution denied")
        }
    }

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
