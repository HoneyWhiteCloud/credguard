package com.credguard.app.data

import com.credguard.app.ui.designsystem.ThemeTraits
import org.json.JSONObject
import java.io.*
import java.util.zip.*

data class ConfigBackup(val toml: ByteArray, val appearance: ThemeTraits) {
    fun write(output: OutputStream) {
        require(toml.size in 1..MAX_CONFIG)
        ZipOutputStream(output).use { zip ->
            for ((name, data) in listOf("config.toml" to toml, "appearance.json" to appearance.json().toString().toByteArray())) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }

    companion object {
        private const val MAX_CONFIG = 256 * 1024

        fun read(input: InputStream): ConfigBackup {
            val parts = mutableMapOf<String, ByteArray>()
            ZipInputStream(input).use { zip ->
                while (true) {
                    val name = zip.nextEntry?.name ?: break
                    require(name in setOf("config.toml", "appearance.json") && name !in parts)
                    val max = if (name == "config.toml") MAX_CONFIG else 4096
                    val data = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        require(data.size() + n <= max)
                        data.write(buffer, 0, n)
                    }
                    require(data.size() > 0)
                    parts[name] = data.toByteArray()
                }
            }
            val traits = ThemeTraits.decode(JSONObject(parts.getValue("appearance.json").decodeToString()))
            return ConfigBackup(parts.getValue("config.toml"), traits)
        }
    }
}

fun CredGuardConfig.mergeAllowlists(imported: CredGuardConfig) = copy(
    allowedEscalationUids = (allowedEscalationUids + imported.allowedEscalationUids).distinct(),
    allowedEscalationExes = (allowedEscalationExes + imported.allowedEscalationExes).distinct(),
    allowedEscalationComms = (allowedEscalationComms + imported.allowedEscalationComms).distinct(),
    allowedSyscallComms = (allowedSyscallComms.keys + imported.allowedSyscallComms.keys).associateWith { key ->
        (allowedSyscallComms[key].orEmpty() + imported.allowedSyscallComms[key].orEmpty()).distinct()
    },
)
