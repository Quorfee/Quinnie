package com.quorfee.quinnie.desktop.runner

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Captured output from a single non-interactive local CLI subprocess execution.
 */
data class ProcessExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

/**
 * Abstraction over local OS subprocess execution so local CLI agent providers are fully
 * unit-testable without spawning real binaries.
 */
fun interface ProcessRunner {
    suspend fun run(
        command: List<String>,
        workingDirectory: File,
        timeoutSeconds: Long,
    ): ProcessExecutionResult
}

/**
 * Production [ProcessRunner] spawning unmodified local executables with stdin closed so
 * headless CLI invocations never hang waiting for interactive TTY prompts (ADR-013).
 */
class JvmProcessRunner : ProcessRunner {
    override suspend fun run(
        command: List<String>,
        workingDirectory: File,
        timeoutSeconds: Long,
    ): ProcessExecutionResult = withContext(Dispatchers.IO) {
        require(command.isNotEmpty()) { "Command must not be empty" }
        require(workingDirectory.isDirectory) {
            "Working directory does not exist: ${workingDirectory.absolutePath}"
        }

        val process = ProcessBuilder(command)
            .directory(workingDirectory)
            .start()

        // Close stdin immediately so non-interactive CLI runs never block on terminal prompts
        runCatching { process.outputStream.close() }

        coroutineScope {
            val stdoutDeferred = async(Dispatchers.IO) {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val stderrDeferred = async(Dispatchers.IO) {
                process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }

            val stdout = stdoutDeferred.await()
            val stderr = stderrDeferred.await()
            val exitCode = if (finished) process.exitValue() else -1

            ProcessExecutionResult(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                timedOut = !finished,
            )
        }
    }
}
