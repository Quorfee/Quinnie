package com.quorfee.quinnie.desktop

import com.quorfee.quinnie.desktop.runner.DaemonPollOutcome
import com.quorfee.quinnie.desktop.runner.DesktopForgeFactory
import com.quorfee.quinnie.desktop.runner.DesktopRunnerDaemon
import com.quorfee.quinnie.desktop.runner.FileProcessedRequestStore
import com.quorfee.quinnie.desktop.runner.GoogleCliBackend
import com.quorfee.quinnie.desktop.runner.JvmProcessRunner
import com.quorfee.quinnie.desktop.runner.LocalCliConfig
import com.quorfee.quinnie.desktop.runner.LocalGeminiAgentProvider
import com.quorfee.quinnie.desktop.runner.WorkspaceResolver
import com.quorfee.quinnie.forge.github.GitHubForgeModule
import com.quorfee.quinnie.shared.QuinnieBrand
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.runBlocking
import java.io.File

fun startupBanner(): String =
    "${QuinnieBrand.APP_NAME} ${QuinnieBrand.BYLINE} — desktop companion local runner (forge=${GitHubForgeModule.FORGE_ID})"

data class DesktopCliArgs(
    val command: String = "help",
    val configPath: File = defaultConfigFile(),
    val statePath: File = defaultStateFile(),
    val workspaceRoot: File = File(System.getProperty("user.dir")),
    val cliBackend: GoogleCliBackend = GoogleCliBackend.ANTIGRAVITY_AGY,
    val pollIntervalSeconds: Long = 30L,
    val once: Boolean = false,
) {
    companion object {
        fun defaultAppDir(): File = File(System.getProperty("user.home"), ".quinnie")
        fun defaultConfigFile(): File = File(defaultAppDir(), "quinnie-config.json")
        fun defaultStateFile(): File = File(defaultAppDir(), "desktop-processed.json")

        fun parse(args: Array<String>): DesktopCliArgs {
            if (args.isEmpty()) return DesktopCliArgs(command = "help")
            var command = "help"
            var configPath = defaultConfigFile()
            var statePath = defaultStateFile()
            var workspaceRoot = File(System.getProperty("user.dir"))
            var cliBackend = GoogleCliBackend.ANTIGRAVITY_AGY
            var pollIntervalSeconds = 30L
            var once = false

            var i = 0
            if (!args[0].startsWith("-")) {
                command = args[0].lowercase()
                i = 1
            }
            while (i < args.size) {
                when (val arg = args[i]) {
                    "--once" -> once = true
                    "--config" -> {
                        configPath = File(requireNotNull(args.getOrNull(++i)) { "--config requires a file path" })
                    }
                    "--state" -> {
                        statePath = File(requireNotNull(args.getOrNull(++i)) { "--state requires a file path" })
                    }
                    "--workspace" -> {
                        workspaceRoot = File(requireNotNull(args.getOrNull(++i)) { "--workspace requires a directory path" })
                    }
                    "--cli" -> {
                        val raw = requireNotNull(args.getOrNull(++i)) { "--cli requires 'agy' or 'gemini'" }
                        cliBackend = when (raw.lowercase()) {
                            "agy", "antigravity" -> GoogleCliBackend.ANTIGRAVITY_AGY
                            "gemini", "gemini-cli" -> GoogleCliBackend.GEMINI_CLI
                            else -> throw IllegalArgumentException("Unsupported --cli value '$raw' (use 'agy' or 'gemini')")
                        }
                    }
                    "--interval" -> {
                        pollIntervalSeconds = requireNotNull(args.getOrNull(++i)) { "--interval requires seconds" }.toLong()
                    }
                    "-h", "--help" -> command = "help"
                    else -> throw IllegalArgumentException("Unknown argument: $arg")
                }
                i++
            }
            return DesktopCliArgs(
                command = command,
                configPath = configPath,
                statePath = statePath,
                workspaceRoot = workspaceRoot,
                cliBackend = cliBackend,
                pollIntervalSeconds = pollIntervalSeconds,
                once = once,
            )
        }
    }
}

/**
 * Environment-variable secret lookup used until T1.6.3 wires native OS credential stores.
 * Never writes secrets to disk.
 */
private class EnvFallbackSecretStore : SecretStore {
    override suspend fun putSecret(keystoreRef: String, secret: String) {
        error("EnvFallbackSecretStore is read-only; OS credential store arrives in T1.6.3 (#31).")
    }

    override suspend fun getSecret(keystoreRef: String): String? {
        val envKey = "QUINN_SECRET_" + keystoreRef.uppercase().replace(Regex("[^A-Z0-9]+"), "_")
        return System.getenv(envKey)?.takeIf { it.isNotBlank() }
            ?: System.getenv("QUINN_FORGE_TOKEN")?.takeIf { it.isNotBlank() }
    }

    override suspend fun deleteSecret(keystoreRef: String) = Unit

    override suspend fun hasSecret(keystoreRef: String): Boolean = getSecret(keystoreRef) != null
}

fun defaultDesktopForgeFactory(): DesktopForgeFactory = DesktopForgeFactory { forgeId, tokenProvider ->
    when (forgeId.trim().lowercase()) {
        GitHubForgeModule.FORGE_ID -> GitHubForgeModule.createProvider(tokenProvider = tokenProvider)
        else -> throw IllegalArgumentException("Unsupported forge provider: '$forgeId'")
    }
}

fun main(args: Array<String>) {
    println(startupBanner())
    val parsed = try {
        DesktopCliArgs.parse(args)
    } catch (e: Exception) {
        System.err.println("Error: ${e.message}")
        printUsage()
        return
    }

    if (parsed.command != "run") {
        printUsage()
        return
    }

    val configStore = JsonFileConfigStore(parsed.configPath)
    val secretStore = EnvFallbackSecretStore()
    val processedStore = FileProcessedRequestStore(parsed.statePath)
    val workspaceResolver = WorkspaceResolver { repo ->
        listOf(
            File(parsed.workspaceRoot, "${repo.owner}/${repo.name}"),
            File(parsed.workspaceRoot, repo.name),
            parsed.workspaceRoot,
        ).firstOrNull { File(it, ".git").exists() }
    }

    val cliConfig = LocalCliConfig(backend = parsed.cliBackend)
    val processRunner = JvmProcessRunner()
    val daemon = DesktopRunnerDaemon(
        configStore = configStore,
        secretStore = secretStore,
        forgeFactory = defaultDesktopForgeFactory(),
        workspaceResolver = workspaceResolver,
        processedStore = processedStore,
        localProvidersByKind = mapOf(
            AgentKind.GEMINI to { forge ->
                LocalGeminiAgentProvider(
                    config = cliConfig,
                    processRunner = processRunner,
                    workspaceResolver = workspaceResolver,
                    forgeProviderLookup = { forge },
                    kind = AgentKind.GEMINI,
                )
            },
        ),
    )

    runBlocking {
        if (parsed.once) {
            when (val outcome = daemon.pollOnce()) {
                is DaemonPollOutcome.Completed ->
                    println("Completed poll for '${outcome.project.name}': dispatched ${outcome.dispatched.size} request(s).")
                DaemonPollOutcome.NoActiveProject ->
                    println("No active project configured in ${parsed.configPath.absolutePath}.")
                DaemonPollOutcome.NoLocalAgentsAssigned ->
                    println("Active project has no locally assigned agents.")
                is DaemonPollOutcome.Failure ->
                    System.err.println("Poll failed: ${outcome.error.message}")
            }
        } else {
            daemon.runLoop(pollIntervalMillis = parsed.pollIntervalSeconds * 1_000L)
        }
    }
}

private fun printUsage() {
    println(
        """
        Usage:
          quinnie-desktop run [--once] [--config <path>] [--workspace <dir>] [--cli agy|gemini] [--interval <seconds>]
        """.trimIndent(),
    )
}
