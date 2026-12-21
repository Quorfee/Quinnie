package com.quorfee.quinnie.desktop.storage

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OsCredentialSecretStoreTest {

    private data class CapturedCall(
        val command: List<String>,
        val stdin: String?,
        val timeoutSeconds: Long,
    )

    @Test
    fun detectsMacOsLinuxWindowsAndUnsupported() {
        assertEquals(DesktopOs.MACOS, DesktopOs.detect("Mac OS X"))
        assertEquals(DesktopOs.MACOS, DesktopOs.detect("Darwin"))
        assertEquals(DesktopOs.LINUX, DesktopOs.detect("Linux"))
        assertEquals(DesktopOs.LINUX, DesktopOs.detect("FreeBSD"))
        assertEquals(DesktopOs.WINDOWS, DesktopOs.detect("Windows 11"))
        assertEquals(DesktopOs.UNSUPPORTED, DesktopOs.detect("Plan9"))
    }

    @Test
    fun macOsKeychainPassesSecretOnlyViaStdinAndHandlesNotFound() = runBlocking {
        val calls = mutableListOf<CapturedCall>()
        val backing = mutableMapOf<String, String>()

        val store = OsCredentialSecretStore(
            os = DesktopOs.MACOS,
            commandRunner = { cmd, stdin, timeout ->
                calls += CapturedCall(cmd, stdin, timeout)
                when {
                    cmd == listOf("security", "-i") -> {
                        val line = requireNotNull(stdin)
                        assertTrue(line.startsWith("add-generic-password -U -s \"quinnie\" -a \"quinnie.personal.forge_token\" -w "))
                        backing["quinnie.personal.forge_token"] = "ghp_secret\"with\\slash"
                        CredentialCommandResult(0, "", "")
                    }
                    cmd.take(2) == listOf("security", "find-generic-password") -> {
                        val account = cmd[cmd.indexOf("-a") + 1]
                        val value = backing[account]
                        if (value != null) {
                            CredentialCommandResult(0, "$value\n", "")
                        } else {
                            CredentialCommandResult(OsCredentialSecretStore.MACOS_ERR_SEC_ITEM_NOT_FOUND, "", "security: SecKeychainSearchCopyNext: The specified item could not be found in the keychain.")
                        }
                    }
                    cmd.take(2) == listOf("security", "delete-generic-password") -> {
                        val account = cmd[cmd.indexOf("-a") + 1]
                        backing.remove(account)
                        CredentialCommandResult(0, "", "")
                    }
                    else -> error("Unexpected macOS command: $cmd")
                }
            },
        )

        val ref = "quinnie.personal.forge_token"
        val secret = "ghp_secret\"with\\slash"

        assertFalse(store.hasSecret(ref))
        assertNull(store.getSecret(ref))

        store.putSecret(ref, secret)
        // Verify raw secret never appeared in argv
        assertTrue(calls.all { call -> call.command.none { arg -> arg.contains("ghp_secret") } })
        val writeCall = calls.first { it.command == listOf("security", "-i") }
        assertTrue(writeCall.stdin!!.contains("""-w "ghp_secret\"with\\slash""""))

        assertTrue(store.hasSecret(ref))
        assertEquals(secret, store.getSecret(ref))

        store.deleteSecret(ref)
        assertFalse(store.hasSecret(ref))
    }

    @Test
    fun macOsInteractiveStderrFailureThrowsInsteadOfSilentlySucceeding() = runBlocking {
        val store = OsCredentialSecretStore(
            os = DesktopOs.MACOS,
            commandRunner = { _, _, _ ->
                CredentialCommandResult(
                    exitCode = 0,
                    stdout = "",
                    stderr = "security: SecKeychainItemCreateFromContent (<NULL>): User interaction is not allowed.\n",
                )
            },
        )

        try {
            store.putSecret("quinnie.personal.forge_token", "ghp_123")
            fail("Expected OsCredentialStoreException when security -i prints an error")
        } catch (e: OsCredentialStoreException) {
            assertTrue(e.message!!.contains("macOS Keychain write failed"))
        }
    }

    @Test
    fun linuxSecretServiceUsesSecretToolStdinAndDistinguishesNotFoundFromErrors() = runBlocking {
        val calls = mutableListOf<CapturedCall>()
        val backing = mutableMapOf<String, String>()

        val store = OsCredentialSecretStore(
            os = DesktopOs.LINUX,
            commandRunner = { cmd, stdin, timeout ->
                calls += CapturedCall(cmd, stdin, timeout)
                when (cmd.take(2)) {
                    listOf("secret-tool", "store") -> {
                        val account = cmd[cmd.indexOf("account") + 1]
                        backing[account] = requireNotNull(stdin)
                        CredentialCommandResult(0, "", "")
                    }
                    listOf("secret-tool", "lookup") -> {
                        val account = cmd[cmd.indexOf("account") + 1]
                        val value = backing[account]
                        if (value != null) {
                            CredentialCommandResult(0, "$value\n", "")
                        } else {
                            CredentialCommandResult(1, "", "")
                        }
                    }
                    listOf("secret-tool", "clear") -> {
                        val account = cmd[cmd.indexOf("account") + 1]
                        backing.remove(account)
                        CredentialCommandResult(0, "", "")
                    }
                    else -> error("Unexpected Linux command: $cmd")
                }
            },
        )

        val ref = "quinnie.work.forge_token"
        val secret = "github_pat_linux_token_987"

        assertNull(store.getSecret(ref))

        store.putSecret(ref, secret)
        // Raw secret must pass via stdin, never argv
        assertTrue(calls.all { call -> call.command.none { arg -> arg.contains(secret) } })
        assertEquals(secret, calls.first { it.command.take(2) == listOf("secret-tool", "store") }.stdin)

        assertEquals(secret, store.getSecret(ref))
        assertTrue(store.hasSecret(ref))

        store.deleteSecret(ref)
        assertNull(store.getSecret(ref))
    }

    @Test
    fun linuxSecretServiceDbusErrorThrowsOsCredentialStoreException() = runBlocking {
        val store = OsCredentialSecretStore(
            os = DesktopOs.LINUX,
            commandRunner = { _, _, _ ->
                CredentialCommandResult(
                    exitCode = 1,
                    stdout = "",
                    stderr = "secret-tool: Cannot autolaunch D-Bus without X11 \$DISPLAY",
                )
            },
        )

        try {
            store.getSecret("quinnie.personal.forge_token")
            fail("Expected OsCredentialStoreException on D-Bus failure")
        } catch (e: OsCredentialStoreException) {
            assertTrue(e.message!!.contains("Linux Secret Service lookup failed"))
        }
    }

    @Test
    fun windowsCredentialManagerUsesAdvapi32ViaStdinAndNeverLeaksSecretInCommand() = runBlocking {
        val calls = mutableListOf<CapturedCall>()
        val backing = mutableMapOf<String, String>()

        val store = OsCredentialSecretStore(
            os = DesktopOs.WINDOWS,
            commandRunner = { cmd, stdin, timeout ->
                calls += CapturedCall(cmd, stdin, timeout)
                assertEquals("powershell.exe", cmd.first())
                val script = cmd.last()
                assertTrue(script.contains("advapi32.dll"))
                assertTrue(script.contains("CredWriteW"))
                assertTrue(script.contains("CredReadW"))
                assertTrue(script.contains("CredDeleteW"))

                when {
                    script.contains("switch ('put')") -> {
                        backing["quinnie:quinnie.personal.forge_token"] = requireNotNull(stdin)
                        CredentialCommandResult(0, "", "")
                    }
                    script.contains("switch ('get')") -> {
                        val value = backing["quinnie:quinnie.personal.forge_token"]
                        if (value != null) {
                            CredentialCommandResult(0, value, "")
                        } else {
                            CredentialCommandResult(OsCredentialSecretStore.WINDOWS_SCRIPT_NOT_FOUND_EXIT_CODE, "", "")
                        }
                    }
                    script.contains("switch ('delete')") -> {
                        backing.remove("quinnie:quinnie.personal.forge_token")
                        CredentialCommandResult(0, "", "")
                    }
                    else -> error("Unexpected PowerShell script")
                }
            },
        )

        val ref = "quinnie.personal.forge_token"
        val secret = "github_pat_windows_secret_456"

        assertNull(store.getSecret(ref))

        store.putSecret(ref, secret)
        assertTrue(calls.all { call -> call.command.none { arg -> arg.contains(secret) } })
        assertEquals(secret, calls.first { it.stdin != null }.stdin)

        assertEquals(secret, store.getSecret(ref))
        assertTrue(store.hasSecret(ref))

        store.deleteSecret(ref)
        assertNull(store.getSecret(ref))
    }

    @Test
    fun unsupportedOsFailsClosedWithNoPlaintextFallback() = runBlocking {
        val store = OsCredentialSecretStore(
            os = DesktopOs.UNSUPPORTED,
            commandRunner = { _, _, _ -> error("Should never execute command on unsupported OS") },
        )

        try {
            store.putSecret("quinnie.personal.forge_token", "ghp_secret")
            fail("Expected OsCredentialStoreException")
        } catch (e: OsCredentialStoreException) {
            assertTrue(e.message!!.contains("will not store tokens in plaintext files"))
        }
    }

    @Test
    fun rejectsUnsafeKeystoreRefAndMultilineSecrets() = runBlocking {
        val store = OsCredentialSecretStore(
            os = DesktopOs.LINUX,
            commandRunner = { _, _, _ -> error("Should fail validation before invoking OS tool") },
        )

        try {
            store.putSecret("bad ref; rm -rf /", "ghp_valid")
            fail("Expected IllegalArgumentException for unsafe keystoreRef")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        try {
            store.putSecret("quinnie.personal.forge_token", "line1\nline2")
            fail("Expected IllegalArgumentException for multiline secret")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
