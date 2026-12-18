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

    suspend fun hasRoot(): Boolean {
        val res = exec("id -u", timeoutMs = 4_000L)
        return res.exitCode == 0 && res.stdout.trim() == "0"
    }
}
