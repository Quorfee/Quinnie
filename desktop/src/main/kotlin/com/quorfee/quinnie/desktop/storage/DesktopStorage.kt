package com.quorfee.quinnie.desktop.storage

import com.quorfee.quinnie.shared.storage.ConfigStore
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import java.io.File

/**
 * Container wiring the strictly separated Desktop storage layers (ADR-004, R2, R3, T1.6.3):
 * - [secretStore]: Native OS credential store (macOS Keychain / Linux Secret Service /
 *   Windows Credential Manager) for tokens only — never plaintext files.
 * - [configStore]: Ordinary JSON file store outside the keystore sharing the exact
 *   [com.quorfee.quinnie.shared.model.QuinnieConfig] JSON schema with `:phone`.
 */
data class DesktopStorage(
    val secretStore: SecretStore,
    val configStore: ConfigStore,
) {
    companion object {
        const val CONFIG_FILE_NAME = "quinnie-config.json"

        fun defaultConfigFile(userHome: File = File(System.getProperty("user.home"))): File =
            File(File(userHome, ".quinnie"), CONFIG_FILE_NAME)

        fun create(
            configFile: File = defaultConfigFile(),
            os: DesktopOs = DesktopOs.detect(),
            commandRunner: CredentialCommandRunner = JvmCredentialCommandRunner(),
        ): DesktopStorage = DesktopStorage(
            secretStore = OsCredentialSecretStore(os = os, commandRunner = commandRunner),
            configStore = JsonFileConfigStore(configFile),
        )
    }
}
