package com.quorfee.quinnie.desktop.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Result of a native OS credential-store CLI invocation.
 */
data class CredentialCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

/**
 * Abstraction over OS credential-store subprocess execution so macOS Keychain,
 * Linux Secret Service, and Windows Credential Manager backends are unit-testable
 * on any host OS without modifying the developer's live keyring.
 */
fun interface CredentialCommandRunner {
    suspend fun run(
        command: List<String>,
        stdin: String?,
        timeoutSeconds: Long,
    ): CredentialCommandResult
}

/**
 * Production [CredentialCommandRunner] passing optional secret payloads exclusively over
 * process `stdin` (never command-line arguments or temporary files).
 */
class JvmCredentialCommandRunner : CredentialCommandRunner {
    override suspend fun run(
        command: List<String>,
        stdin: String?,
        timeoutSeconds: Long,
    ): CredentialCommandResult = withContext(Dispatchers.IO) {
        require(command.isNotEmpty()) { "Command must not be empty" }

        val process = try {
            ProcessBuilder(command).start()
        } catch (e: IOException) {
            throw OsCredentialStoreException(
                "Failed to launch OS credential store tool '${command.first()}': ${e.message}",
                e,
            )
        }

        coroutineScope {
            val stdoutDeferred = async(Dispatchers.IO) {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val stderrDeferred = async(Dispatchers.IO) {
                process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }

            // Write secret (if any) over stdin and close immediately so processes never hang.
            runCatching {
                process.outputStream.use { out ->
                    if (stdin != null) {
                        out.write(stdin.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
            }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }

            val stdout = stdoutDeferred.await()
            val stderr = stderrDeferred.await()
            val exitCode = if (finished) process.exitValue() else -1

            CredentialCommandResult(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                timedOut = !finished,
            )
        }
    }
}
