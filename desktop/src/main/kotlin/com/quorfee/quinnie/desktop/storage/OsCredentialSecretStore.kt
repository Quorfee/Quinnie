package com.quorfee.quinnie.desktop.storage

import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * Desktop operating systems with native credential store support (T1.6.3, ADR-004).
 */
enum class DesktopOs {
    MACOS,
    LINUX,
    WINDOWS,
    UNSUPPORTED,
    ;

    companion object {
        fun detect(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
            val normalized = osName.trim().lowercase(Locale.ROOT)
            return when {
                normalized.contains("mac") || normalized.contains("darwin") -> MACOS
                normalized.contains("win") -> WINDOWS
                normalized.contains("nux") ||
                    normalized.contains("nix") ||
                    normalized.contains("aix") ||
                    normalized.contains("bsd") -> LINUX
                else -> UNSUPPORTED
            }
        }
    }
}

/**
 * Thrown when the native OS credential store is unavailable, locked, or returns an error.
 * Quinnie fails closed rather than falling back to plaintext files (ADR-004).
 */
class OsCredentialStoreException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Cross-platform native OS credential-store [SecretStore] for `:desktop` (T1.6.3, ADR-004, R2).
 *
 * Delegates exclusively to the platform's credential manager and never persists raw secrets
 * to plaintext files or passes secret values on command-line arguments:
 * - **macOS**: Keychain via `/usr/bin/security` (writes via `security -i` stdin).
 * - **Linux**: Secret Service (GNOME Keyring / KWallet) via `secret-tool` (writes via stdin).
 * - **Windows**: Windows Credential Manager via PowerShell + Win32 `advapi32.dll`
 *   (`CredWriteW` / `CredReadW` / `CredDeleteW`, writes via stdin).
 *
 * Strictly scoped to Quinnie's own `quinnie` service entries; never inspects or touches
 * third-party or Google/Antigravity OAuth caches (ADR-013).
 */
class OsCredentialSecretStore(
    val os: DesktopOs = DesktopOs.detect(),
    private val commandRunner: CredentialCommandRunner = JvmCredentialCommandRunner(),
    private val timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
) : SecretStore {

    private val mutex = Mutex()

    override suspend fun putSecret(keystoreRef: String, secret: String): Unit = mutex.withLock {
        val ref = normalizeRef(keystoreRef)
        validateSecret(secret)

        when (os) {
            DesktopOs.MACOS -> putMacOs(ref, secret)
            DesktopOs.LINUX -> putLinux(ref, secret)
            DesktopOs.WINDOWS -> putWindows(ref, secret)
            DesktopOs.UNSUPPORTED -> throw unsupportedOsError()
        }
    }

    override suspend fun getSecret(keystoreRef: String): String? = mutex.withLock {
        val ref = normalizeRef(keystoreRef)

        when (os) {
            DesktopOs.MACOS -> getMacOs(ref)
            DesktopOs.LINUX -> getLinux(ref)
            DesktopOs.WINDOWS -> getWindows(ref)
            DesktopOs.UNSUPPORTED -> throw unsupportedOsError()
        }
    }

    override suspend fun deleteSecret(keystoreRef: String): Unit = mutex.withLock {
        val ref = normalizeRef(keystoreRef)

        when (os) {
            DesktopOs.MACOS -> deleteMacOs(ref)
            DesktopOs.LINUX -> deleteLinux(ref)
            DesktopOs.WINDOWS -> deleteWindows(ref)
            DesktopOs.UNSUPPORTED -> throw unsupportedOsError()
        }
    }

    override suspend fun hasSecret(keystoreRef: String): Boolean =
        getSecret(keystoreRef) != null

    // -------------------------------------------------------------------------
    // macOS Keychain (`security`)
    // -------------------------------------------------------------------------

    private suspend fun putMacOs(ref: String, secret: String) {
        val interactiveCommand = buildString {
            append("add-generic-password -U -s \"")
            append(SERVICE_NAME)
            append("\" -a \"")
            append(ref)
            append("\" -w \"")
            append(escapeSecurityInteractiveArg(secret))
            append("\"\n")
        }
        val result = commandRunner.run(
            command = listOf("security", "-i"),
            stdin = interactiveCommand,
            timeoutSeconds = timeoutSeconds,
        )
        val hasSecurityError = result.stderr
            .lineSequence()
            .any { it.trimStart().startsWith("security:") }
        if (result.timedOut || result.exitCode != 0 || hasSecurityError) {
            throw OsCredentialStoreException(
                "macOS Keychain write failed for '$ref' (exit=${result.exitCode}, timedOut=${result.timedOut}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun getMacOs(ref: String): String? {
        val result = commandRunner.run(
            command = listOf("security", "find-generic-password", "-s", SERVICE_NAME, "-a", ref, "-w"),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut) {
            throw OsCredentialStoreException("macOS Keychain lookup timed out for '$ref'.")
        }
        return when (result.exitCode) {
            0 -> result.stdout.trimEnd('\r', '\n').ifEmpty { null }
            MACOS_ERR_SEC_ITEM_NOT_FOUND -> null
            else -> throw OsCredentialStoreException(
                "macOS Keychain lookup failed for '$ref' (exit=${result.exitCode}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun deleteMacOs(ref: String) {
        val result = commandRunner.run(
            command = listOf("security", "delete-generic-password", "-s", SERVICE_NAME, "-a", ref),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut) {
            throw OsCredentialStoreException("macOS Keychain delete timed out for '$ref'.")
        }
        if (result.exitCode != 0 && result.exitCode != MACOS_ERR_SEC_ITEM_NOT_FOUND) {
            throw OsCredentialStoreException(
                "macOS Keychain delete failed for '$ref' (exit=${result.exitCode}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    // -------------------------------------------------------------------------
    // Linux Secret Service (`secret-tool`)
    // -------------------------------------------------------------------------

    private suspend fun putLinux(ref: String, secret: String) {
        val result = commandRunner.run(
            command = listOf(
                "secret-tool",
                "store",
                "--label=Quinnie ($ref)",
                "service",
                SERVICE_NAME,
                "account",
                ref,
            ),
            stdin = secret,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut || result.exitCode != 0) {
            throw OsCredentialStoreException(
                "Linux Secret Service write failed for '$ref' (exit=${result.exitCode}, timedOut=${result.timedOut}). " +
                    "Ensure libsecret-tools ('secret-tool') is installed and your desktop keyring is unlocked. " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun getLinux(ref: String): String? {
        val result = commandRunner.run(
            command = listOf("secret-tool", "lookup", "service", SERVICE_NAME, "account", ref),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut) {
            throw OsCredentialStoreException("Linux Secret Service lookup timed out for '$ref'.")
        }
        return when {
            result.exitCode == 0 -> result.stdout.trimEnd('\r', '\n').ifEmpty { null }
            result.exitCode == 1 && result.stderr.isBlank() -> null
            else -> throw OsCredentialStoreException(
                "Linux Secret Service lookup failed for '$ref' (exit=${result.exitCode}). " +
                    "Ensure libsecret-tools ('secret-tool') is installed and your desktop keyring is unlocked. " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun deleteLinux(ref: String) {
        val result = commandRunner.run(
            command = listOf("secret-tool", "clear", "service", SERVICE_NAME, "account", ref),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut || result.exitCode != 0) {
            throw OsCredentialStoreException(
                "Linux Secret Service delete failed for '$ref' (exit=${result.exitCode}, timedOut=${result.timedOut}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    // -------------------------------------------------------------------------
    // Windows Credential Manager (`powershell.exe` + advapi32.dll)
    // -------------------------------------------------------------------------

    private suspend fun putWindows(ref: String, secret: String) {
        val target = "$SERVICE_NAME:$ref"
        val script = buildWindowsScript(action = "put", target = target, account = ref)
        val result = commandRunner.run(
            command = windowsPowerShellCommand(script),
            stdin = secret,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut || result.exitCode != 0) {
            throw OsCredentialStoreException(
                "Windows Credential Manager write failed for '$ref' (exit=${result.exitCode}, timedOut=${result.timedOut}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun getWindows(ref: String): String? {
        val target = "$SERVICE_NAME:$ref"
        val script = buildWindowsScript(action = "get", target = target, account = ref)
        val result = commandRunner.run(
            command = windowsPowerShellCommand(script),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut) {
            throw OsCredentialStoreException("Windows Credential Manager lookup timed out for '$ref'.")
        }
        return when (result.exitCode) {
            0 -> result.stdout.trimEnd('\r', '\n').ifEmpty { null }
            WINDOWS_SCRIPT_NOT_FOUND_EXIT_CODE -> null
            else -> throw OsCredentialStoreException(
                "Windows Credential Manager lookup failed for '$ref' (exit=${result.exitCode}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private suspend fun deleteWindows(ref: String) {
        val target = "$SERVICE_NAME:$ref"
        val script = buildWindowsScript(action = "delete", target = target, account = ref)
        val result = commandRunner.run(
            command = windowsPowerShellCommand(script),
            stdin = null,
            timeoutSeconds = timeoutSeconds,
        )
        if (result.timedOut) {
            throw OsCredentialStoreException("Windows Credential Manager delete timed out for '$ref'.")
        }
        if (result.exitCode != 0 && result.exitCode != WINDOWS_SCRIPT_NOT_FOUND_EXIT_CODE) {
            throw OsCredentialStoreException(
                "Windows Credential Manager delete failed for '$ref' (exit=${result.exitCode}). " +
                    sanitizeStderr(result.stderr),
            )
        }
    }

    private fun windowsPowerShellCommand(script: String): List<String> = listOf(
        "powershell.exe",
        "-NoProfile",
        "-NonInteractive",
        "-ExecutionPolicy",
        "Bypass",
        "-Command",
        script,
    )

    private fun unsupportedOsError(): OsCredentialStoreException = OsCredentialStoreException(
        "Unsupported OS for native credential storage ('${System.getProperty("os.name").orEmpty()}'). " +
            "Quinnie requires macOS Keychain, Linux Secret Service, or Windows Credential Manager " +
            "and will not store tokens in plaintext files (ADR-004).",
    )

    private fun sanitizeStderr(stderr: String): String =
        stderr.trim().take(240)

    companion object {
        const val SERVICE_NAME = "quinnie"
        const val DEFAULT_TIMEOUT_SECONDS = 15L
        const val MACOS_ERR_SEC_ITEM_NOT_FOUND = 44
        const val WINDOWS_SCRIPT_NOT_FOUND_EXIT_CODE = 44

        private val SAFE_KEYSTORE_REF_REGEX = Regex("^[A-Za-z0-9._:@/-]+$")

        internal fun normalizeRef(keystoreRef: String): String {
            val trimmed = keystoreRef.trim()
            require(trimmed.isNotBlank()) { "keystoreRef must not be blank" }
            require(SAFE_KEYSTORE_REF_REGEX.matches(trimmed)) {
                "keystoreRef '$trimmed' contains unsupported characters (allowed: A-Z, a-z, 0-9, . _ : @ / -)"
            }
            return trimmed
        }

        internal fun validateSecret(secret: String) {
            require(secret.isNotBlank()) { "Secret value must not be blank" }
            require('\n' !in secret && '\r' !in secret && '\u0000' !in secret) {
                "Secret value must be a single line without control characters"
            }
        }

        internal fun escapeSecurityInteractiveArg(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")

        internal fun buildWindowsScript(action: String, target: String, account: String): String = """
            ${'$'}ErrorActionPreference = 'Stop'
            Add-Type -TypeDefinition @'
            using System;
            using System.Runtime.InteropServices;
            using System.Text;
            public static class QuinnieWinCred {
                [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
                public struct CREDENTIAL {
                    public uint Flags;
                    public uint Type;
                    public string TargetName;
                    public string Comment;
                    public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
                    public uint CredentialBlobSize;
                    public IntPtr CredentialBlob;
                    public uint Persist;
                    public uint AttributeCount;
                    public IntPtr Attributes;
                    public string TargetAlias;
                    public string UserName;
                }
                [DllImport("advapi32.dll", EntryPoint = "CredWriteW", CharSet = CharSet.Unicode, SetLastError = true)]
                public static extern bool CredWrite([In] ref CREDENTIAL userCredential, [In] uint flags);
                [DllImport("advapi32.dll", EntryPoint = "CredReadW", CharSet = CharSet.Unicode, SetLastError = true)]
                public static extern bool CredRead(string target, uint type, uint reservedFlag, out IntPtr credentialPtr);
                [DllImport("advapi32.dll", EntryPoint = "CredDeleteW", CharSet = CharSet.Unicode, SetLastError = true)]
                public static extern bool CredDelete(string target, uint type, uint flags);
                [DllImport("advapi32.dll", EntryPoint = "CredFree", SetLastError = true)]
                public static extern void CredFree([In] IntPtr cred);
                public static int Write(string target, string user, string secret) {
                    byte[] bytes = Encoding.Unicode.GetBytes(secret);
                    IntPtr blob = Marshal.AllocHGlobal(bytes.Length);
                    try {
                        Marshal.Copy(bytes, 0, blob, bytes.Length);
                        CREDENTIAL cred = new CREDENTIAL {
                            Type = 1,
                            TargetName = target,
                            UserName = user,
                            CredentialBlob = blob,
                            CredentialBlobSize = (uint)bytes.Length,
                            Persist = 2
                        };
                        return CredWrite(ref cred, 0) ? 0 : Marshal.GetLastWin32Error();
                    } finally {
                        Array.Clear(bytes, 0, bytes.Length);
                        for (int i = 0; i < bytes.Length; i++) Marshal.WriteByte(blob, i, 0);
                        Marshal.FreeHGlobal(blob);
                    }
                }
                public static int Read(string target, out string secret) {
                    secret = null;
                    IntPtr ptr;
                    if (!CredRead(target, 1, 0, out ptr)) return Marshal.GetLastWin32Error();
                    try {
                        CREDENTIAL cred = Marshal.PtrToStructure<CREDENTIAL>(ptr);
                        if (cred.CredentialBlob == IntPtr.Zero || cred.CredentialBlobSize == 0) return 0;
                        byte[] bytes = new byte[cred.CredentialBlobSize];
                        Marshal.Copy(cred.CredentialBlob, bytes, 0, bytes.Length);
                        secret = Encoding.Unicode.GetString(bytes);
                        Array.Clear(bytes, 0, bytes.Length);
                        return 0;
                    } finally {
                        CredFree(ptr);
                    }
                }
                public static int Delete(string target) {
                    return CredDelete(target, 1, 0) ? 0 : Marshal.GetLastWin32Error();
                }
            }
            '@
            ${'$'}target = '$target'
            ${'$'}account = '$account'
            switch ('$action') {
                'put' {
                    ${'$'}secret = [Console]::In.ReadToEnd().TrimEnd("`r", "`n")
                    ${'$'}err = [QuinnieWinCred]::Write(${'$'}target, ${'$'}account, ${'$'}secret)
                    if (${'$'}err -ne 0) { [Console]::Error.WriteLine("Win32 error: ${'$'}err"); exit ${'$'}err }
                }
                'get' {
                    ${'$'}secret = ${'$'}null
                    ${'$'}err = [QuinnieWinCred]::Read(${'$'}target, [ref]${'$'}secret)
                    if (${'$'}err -eq 1168) { exit $WINDOWS_SCRIPT_NOT_FOUND_EXIT_CODE }
                    if (${'$'}err -ne 0) { [Console]::Error.WriteLine("Win32 error: ${'$'}err"); exit ${'$'}err }
                    if (${'$'}null -ne ${'$'}secret) { [Console]::Out.Write(${'$'}secret) }
                }
                'delete' {
                    ${'$'}err = [QuinnieWinCred]::Delete(${'$'}target)
                    if (${'$'}err -eq 1168) { exit 0 }
                    if (${'$'}err -ne 0) { [Console]::Error.WriteLine("Win32 error: ${'$'}err"); exit ${'$'}err }
                }
            }
        """.trimIndent()
    }
}
