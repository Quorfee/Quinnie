package com.quorfee.quinnie.phone.storage

import android.content.Context
import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import java.io.File

/**
 * Container wiring the strictly separated Phone storage layers (ADR-004, R2, R3):
 * - [secretStore]: Android Keystore AES-256-GCM store for tokens only.
 * - [configStore]: Ordinary JSON file store outside the keystore for non-secret config.
 */
data class PhoneStorage(
    val secretStore: SecretStore,
    val configStore: ConfigStore,
) {
    companion object {
        const val CONFIG_FILE_NAME = "quinnie-config.json"

        fun create(context: Context): PhoneStorage {
            val appContext = context.applicationContext
            return PhoneStorage(
                secretStore = AndroidKeystoreSecretStore.create(appContext),
                configStore = JsonFileConfigStore(File(appContext.filesDir, CONFIG_FILE_NAME)),
            )
        }
    }
}
