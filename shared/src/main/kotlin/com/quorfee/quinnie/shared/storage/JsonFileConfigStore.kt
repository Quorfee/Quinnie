package com.quorfee.quinnie.shared.storage

import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.model.QuinnieConfigJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Atomic, coroutine-safe JSON file implementation of [ConfigStore].
 *
 * Reusable across Android (`context.filesDir/quinnie-config.json`) and Desktop JVM
 * (`~/.config/quinnie/config.json`) so Phone and Desktop share one exact config schema.
 */
class JsonFileConfigStore(
    private val configFile: File,
) : ConfigStore {

    private val mutex = Mutex()

    override suspend fun load(): QuinnieConfig = mutex.withLock {
        readFromDisk()
    }

    override suspend fun save(config: QuinnieConfig): Unit = mutex.withLock {
        writeToDisk(config)
    }

    override suspend fun update(transform: (QuinnieConfig) -> QuinnieConfig): QuinnieConfig =
        mutex.withLock {
            val current = readFromDisk()
            val updated = transform(current)
            writeToDisk(updated)
            updated
        }

    override suspend fun exportJson(): String = mutex.withLock {
        QuinnieConfigJson.encode(readFromDisk())
    }

    override suspend fun importJson(rawJson: String): QuinnieConfig = mutex.withLock {
        val parsed = QuinnieConfigJson.decode(rawJson)
        writeToDisk(parsed)
        parsed
    }

    private suspend fun readFromDisk(): QuinnieConfig = withContext(Dispatchers.IO) {
        if (!configFile.exists() || configFile.length() == 0L) {
            return@withContext QuinnieConfig()
        }
        val raw = configFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) {
            return@withContext QuinnieConfig()
        }
        QuinnieConfigJson.decode(raw)
    }

    private suspend fun writeToDisk(config: QuinnieConfig) = withContext(Dispatchers.IO) {
        configFile.parentFile?.let { parent ->
            if (!parent.exists()) {
                parent.mkdirs()
            }
        }
        val encoded = QuinnieConfigJson.encode(config)
        val tempFile = File(configFile.parentFile, "${configFile.name}.tmp")
        tempFile.writeText(encoded, Charsets.UTF_8)
        try {
            Files.move(
                tempFile.toPath(),
                configFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            // Fallback when filesystem doesn't support ATOMIC_MOVE
            Files.move(
                tempFile.toPath(),
                configFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
