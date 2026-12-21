package com.quorfee.quinnie.desktop

import com.quorfee.quinnie.desktop.runner.DaemonPollOutcome
import com.quorfee.quinnie.desktop.runner.DesktopForgeFactory
import com.quorfee.quinnie.desktop.runner.DesktopRunnerDaemon
import com.quorfee.quinnie.desktop.runner.FileProcessedRequestStore
import com.quorfee.quinnie.desktop.runner.GoogleCliBackend
import com.quorfee.quinnie.desktop.runner.JvmProcessRunner
import com.quorfee.quinnie.desktop.runner.LocalClaudeAgentProvider
import com.quorfee.quinnie.desktop.runner.LocalClaudeCliConfig
import com.quorfee.quinnie.desktop.runner.LocalCliConfig
import com.quorfee.quinnie.desktop.runner.LocalGeminiAgentProvider
import com.quorfee.quinnie.desktop.runner.WorkspaceResolver
import com.quorfee.quinnie.desktop.storage.CredentialPresence
import com.quorfee.quinnie.desktop.storage.DesktopConfigManager
import com.quorfee.quinnie.desktop.storage.DesktopStorage
import com.quorfee.quinnie.forge.github.GitHubForgeModule
import com.quorfee.quinnie.shared.QuinnieBrand
import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CredentialKind
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

fun startupBanner(): String =
    "${QuinnieBrand.APP_NAME} ${QuinnieBrand.BYLINE} — desktop companion local runner (forge=${GitHubForgeModule.FORGE_ID})"

data class DesktopCliArgs(
    val command: String = "help",
    val subcommand: String? = null,
    val configPath: File = defaultConfigFile(),
    val statePath: File = defaultStateFile(),
    val workspaceRoot: File = File(System.getProperty("user.dir")),
    val cliBackend: GoogleCliBackend = GoogleCliBackend.ANTIGRAVITY_AGY,
    val claudeExecutable: String = LocalClaudeCliConfig.DEFAULT_EXECUTABLE,
    val pollIntervalSeconds: Long = 30L,
    val once: Boolean = false,
    val inputFile: File? = null,
    val inputFromStdin: Boolean = false,
    val outputFile: File? = null,
    val profileId: String? = null,
    val projectId: String? = null,
    val credentialKind: CredentialKind = CredentialKind.FORGE_TOKEN,
) {
    companion object {
        fun defaultAppDir(): File = File(System.getProperty("user.home"), ".quinnie")
        fun defaultConfigFile(): File = DesktopStorage.defaultConfigFile()
        fun defaultStateFile(): File = File(defaultAppDir(), "desktop-processed.json")

        fun parse(args: Array<String>): DesktopCliArgs {
            if (args.isEmpty()) return DesktopCliArgs(command = "help")
            var command = "help"
            var subcommand: String? = null
            var configPath = defaultConfigFile()
            var statePath = defaultStateFile()
            var workspaceRoot = File(System.getProperty("user.dir"))
            var cliBackend = GoogleCliBackend.ANTIGRAVITY_AGY
            var claudeExecutable = LocalClaudeCliConfig.DEFAULT_EXECUTABLE
            var pollIntervalSeconds = 30L
            var once = false
            var inputFile: File? = null
            var inputFromStdin = false
            var outputFile: File? = null
            var profileId: String? = null
            var projectId: String? = null
            var credentialKind = CredentialKind.FORGE_TOKEN

            var i = 0
            if (!args[0].startsWith("-")) {
                command = args[0].lowercase()
                i = 1
                if ((command == "config" || command == "secret") &&
                    i < args.size &&
                    !args[i].startsWith("-")
                ) {
                    subcommand = args[i].lowercase()
                    i = 2
                }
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
                    "--claude-bin" -> {
                        claudeExecutable = requireNotNull(args.getOrNull(++i)) { "--claude-bin requires an executable path" }
                    }
                    "--interval" -> {
                        pollIntervalSeconds = requireNotNull(args.getOrNull(++i)) { "--interval requires seconds" }.toLong()
                    }
                    "--in", "--file" -> {
                        val raw = requireNotNull(args.getOrNull(++i)) { "$arg requires a file path or '-'" }
                        if (raw == "-") {
                            inputFromStdin = true
                            inputFile = null
                        } else {
                            inputFromStdin = false
                            inputFile = File(raw)
                        }
                    }
                    "--out" -> {
                        outputFile = File(requireNotNull(args.getOrNull(++i)) { "--out requires a file path" })
                    }
                    "--profile" -> {
                        profileId = requireNotNull(args.getOrNull(++i)) { "--profile requires a profile ID" }
                    }
                    "--project" -> {
                        projectId = requireNotNull(args.getOrNull(++i)) { "--project requires a project ID" }
                    }
                    "--kind" -> {
                        val raw = requireNotNull(args.getOrNull(++i)) { "--kind requires 'forge' or 'agent'" }
                        credentialKind = when (raw.lowercase()) {
                            "forge", "forge_token", "forge-token" -> CredentialKind.FORGE_TOKEN
                            "agent", "agent_token", "agent-token" -> CredentialKind.AGENT_TOKEN
                            else -> throw IllegalArgumentException("Unsupported --kind value '$raw' (use 'forge' or 'agent')")
                        }
                    }
                    "-h", "--help" -> command = "help"
                    else -> throw IllegalArgumentException("Unknown argument: $arg")
                }
                i++
            }
            return DesktopCliArgs(
                command = command,
                subcommand = subcommand,
                configPath = configPath,
                statePath = statePath,
                workspaceRoot = workspaceRoot,
                cliBackend = cliBackend,
                claudeExecutable = claudeExecutable,
                pollIntervalSeconds = pollIntervalSeconds,
                once = once,
                inputFile = inputFile,
                inputFromStdin = inputFromStdin,
                outputFile = outputFile,
                profileId = profileId,
                projectId = projectId,
                credentialKind = credentialKind,
            )
        }
    }
}

fun defaultDesktopForgeFactory(): DesktopForgeFactory = DesktopForgeFactory { forgeId, tokenProvider ->
    when (forgeId.trim().lowercase()) {
        GitHubForgeModule.FORGE_ID -> GitHubForgeModule.createProvider(tokenProvider = tokenProvider)
        else -> throw IllegalArgumentException("Unsupported forge provider: '$forgeId'")
    }
}

/**
 * Testable CLI dispatcher for `:desktop` commands (`run`, `config`, `secret`, `help`).
 */
class DesktopCliHandler(
    private val storageFactory: (File) -> DesktopStorage = { configFile ->
        DesktopStorage.create(configFile = configFile)
    },
    private val stdout: (String) -> Unit = ::println,
    private val stderr: (String) -> Unit = { System.err.println(it) },
    private val readStdinText: () -> String = { System.`in`.bufferedReader(Charsets.UTF_8).readText() },
    private val readSecretInput: (String) -> String? = ::defaultReadSecretInput,
) {
    suspend fun execute(args: Array<String>): Int {
        val parsed = try {
            DesktopCliArgs.parse(args)
        } catch (e: Exception) {
            stderr("Error: ${e.message}")
            printUsage(stderr)
            return 2
        }

        return try {
            when (parsed.command) {
                "run" -> handleRun(parsed)
                "config" -> handleConfig(parsed)
                "secret" -> handleSecret(parsed)
                "help" -> {
                    stdout(startupBanner())
                    printUsage(stdout)
                    0
                }
                else -> {
                    stderr("Unknown command: '${parsed.command}'")
                    printUsage(stderr)
                    2
                }
            }
        } catch (e: Exception) {
            stderr("Error: ${e.message ?: e::class.simpleName}")
            1
        }
    }

    private suspend fun handleConfig(parsed: DesktopCliArgs): Int {
        val storage = storageFactory(parsed.configPath)
        val manager = DesktopConfigManager(storage)

        return when (parsed.subcommand) {
            "export" -> {
                val out = parsed.outputFile
                if (out != null) {
                    manager.exportConfigToFile(out)
                    stdout("Exported non-secret Quinnie config to ${out.absolutePath}.")
                } else {
                    // Emit pure JSON on stdout so `quinnie-desktop config export > config.json` works cleanly.
                    stdout(manager.exportConfigJson())
                }
                0
            }
            "import" -> {
                val summary = when {
                    parsed.inputFromStdin -> manager.importConfigJson(readStdinText())
                    parsed.inputFile != null -> manager.importConfigFromFile(parsed.inputFile)
                    else -> {
                        stderr("Error: 'config import' requires --in <file> (or --in - for stdin).")
                        return 2
                    }
                }
                val activeName = summary.config.activeProject()?.name ?: "(none)"
                stdout(
                    "Imported ${summary.config.profiles.size} profile(s) and " +
                        "${summary.config.projects.size} project(s) into ${parsed.configPath.absolutePath} " +
                        "(active project: $activeName).",
                )
                if (summary.keystoreCheckError != null) {
                    stderr("Warning: could not check OS credential store: ${summary.keystoreCheckError}")
                } else if (summary.missingCredentials.isNotEmpty()) {
                    stdout("Missing OS credential store token(s):")
                    summary.missingCredentials.forEach { ref ->
                        stdout("  - profile '${ref.profileId}' (${ref.kind.name.lowercase()} -> ${ref.keystoreRef})")
                        stdout("    Run: quinnie-desktop secret set --profile ${ref.profileId}")
                    }
                } else {
                    stdout("All referenced profile credentials are present in the OS credential store.")
                }
                0
            }
            "show" -> {
                val status = manager.inspectStatus()
                stdout("Config: ${parsed.configPath.absolutePath}")
                stdout("Active project: ${status.activeProject?.let { "${it.name} (${it.id})" } ?: "(none)"}")
                stdout("Profiles (${status.config.profiles.size}):")
                status.config.profiles.forEach { profile ->
                    stdout("  - ${profile.id} [${profile.name}] forge=${profile.forge}")
                }
                stdout("Credentials (OS credential store):")
                if (status.credentials.isEmpty()) {
                    stdout("  (none)")
                } else {
                    status.credentials.forEach { item ->
                        val state = when (val presence = item.presence) {
                            CredentialPresence.Stored -> "stored"
                            CredentialPresence.Missing -> "missing"
                            is CredentialPresence.Unavailable -> "unavailable (${presence.reason})"
                        }
                        stdout("  - ${item.credentialRef.keystoreRef}: $state")
                    }
                }
                stdout("Projects (${status.config.projects.size}):")
                status.config.projects.forEach { project ->
                    val marker = if (project.id == status.config.activeProjectId) "*" else " "
                    val repos = project.repos.joinToString(", ") { it.fullName }.ifEmpty { "(no repos)" }
                    val agents = project.agentAssignments.joinToString(", ") {
                        "${it.agent.name.lowercase()}:${it.runsWhere.name.lowercase()}"
                    }.ifEmpty { "(no agents)" }
                    stdout(" $marker ${project.id} [${project.name}] profile=${project.profileId} repos=[$repos] agents=[$agents]")
                }
                0
            }
            "activate" -> {
                val projectId = parsed.projectId ?: run {
                    stderr("Error: 'config activate' requires --project <project-id>.")
                    return 2
                }
                val updated = manager.setActiveProject(projectId)
                val active = updated.activeProject()
                stdout("Active project set to '${active?.name ?: projectId}' ($projectId).")
                0
            }
            else -> {
                stderr("Error: 'config' requires a subcommand: export | import | show | activate.")
                printUsage(stderr)
                2
            }
        }
    }

    private suspend fun handleSecret(parsed: DesktopCliArgs): Int {
        val storage = storageFactory(parsed.configPath)
        val manager = DesktopConfigManager(storage)

        return when (parsed.subcommand) {
            "set" -> {
                val profileId = parsed.profileId ?: run {
                    stderr("Error: 'secret set' requires --profile <profile-id>.")
                    return 2
                }
                val prompt = "Enter ${parsed.credentialKind.name.lowercase()} for profile '$profileId': "
                val token = readSecretInput(prompt)?.trim().orEmpty()
                if (token.isEmpty()) {
                    stderr("Error: No token provided on stdin or console.")
                    return 2
                }
                val ref = manager.setSecret(
                    profileId = profileId,
                    secret = token,
                    kind = parsed.credentialKind,
                )
                stdout("Stored secret in OS credential store under '${ref.keystoreRef}' (never written to config file).")
                0
            }
            "delete" -> {
                val profileId = parsed.profileId ?: run {
                    stderr("Error: 'secret delete' requires --profile <profile-id>.")
                    return 2
                }
                val ref = manager.deleteSecret(profileId = profileId, kind = parsed.credentialKind)
                stdout("Removed secret '${ref.keystoreRef}' from OS credential store.")
                0
            }
            "status" -> {
                val status = manager.inspectStatus()
                val filtered = parsed.profileId?.let { targetId ->
                    status.credentials.filter { it.profile.id == targetId }
                } ?: status.credentials
                if (filtered.isEmpty()) {
                    stdout("No matching profile credentials found in ${parsed.configPath.absolutePath}.")
                    return 0
                }
                filtered.forEach { item ->
                    val state = when (val presence = item.presence) {
                        CredentialPresence.Stored -> "stored"
                        CredentialPresence.Missing -> "missing"
                        is CredentialPresence.Unavailable -> "unavailable (${presence.reason})"
                    }
                    stdout("${item.profile.id} (${item.credentialRef.keystoreRef}): $state")
                }
                0
            }
            else -> {
                stderr("Error: 'secret' requires a subcommand: set | status | delete.")
                printUsage(stderr)
                2
            }
        }
    }

    private suspend fun handleRun(parsed: DesktopCliArgs): Int {
        stdout(startupBanner())
        val storage = storageFactory(parsed.configPath)
        val processedStore = FileProcessedRequestStore(parsed.statePath)
        val workspaceResolver = WorkspaceResolver { repo ->
            listOf(
                File(parsed.workspaceRoot, "${repo.owner}/${repo.name}"),
                File(parsed.workspaceRoot, repo.name),
                parsed.workspaceRoot,
            ).firstOrNull { File(it, ".git").exists() }
        }

        val cliConfig = LocalCliConfig(backend = parsed.cliBackend)
        val claudeConfig = LocalClaudeCliConfig(executable = parsed.claudeExecutable)
        val processRunner = JvmProcessRunner()
        val daemon = DesktopRunnerDaemon(
            configStore = storage.configStore,
            secretStore = storage.secretStore,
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
                AgentKind.CLAUDE to { forge ->
                    LocalClaudeAgentProvider(
                        config = claudeConfig,
                        processRunner = processRunner,
                        workspaceResolver = workspaceResolver,
                        forgeProviderLookup = { forge },
                    )
                },
            ),
            logger = stdout,
        )

        return if (parsed.once) {
            when (val outcome = daemon.pollOnce()) {
                is DaemonPollOutcome.Completed -> {
                    stdout("Completed poll for '${outcome.project.name}': dispatched ${outcome.dispatched.size} request(s).")
                    0
                }
                DaemonPollOutcome.NoActiveProject -> {
                    stdout("No active project configured in ${parsed.configPath.absolutePath}.")
                    0
                }
                DaemonPollOutcome.NoLocalAgentsAssigned -> {
                    stdout("Active project has no locally assigned agents.")
                    0
                }
                is DaemonPollOutcome.Failure -> {
                    stderr("Poll failed: ${outcome.error.message}")
                    1
                }
            }
        } else {
            daemon.runLoop(pollIntervalMillis = parsed.pollIntervalSeconds * 1_000L)
            0
        }
    }

    private fun printUsage(out: (String) -> Unit) {
        out(
            """
            Usage:
              quinnie-desktop run [--once] [--config <path>] [--state <path>] [--workspace <dir>] [--cli agy|gemini] [--claude-bin <path>] [--interval <seconds>]
              quinnie-desktop config export [--config <path>] [--out <file>]
              quinnie-desktop config import --in <file|-> [--config <path>]
              quinnie-desktop config show [--config <path>]
              quinnie-desktop config activate --project <project-id> [--config <path>]
              quinnie-desktop secret set --profile <profile-id> [--kind forge|agent] [--config <path>]
              quinnie-desktop secret status [--profile <profile-id>] [--config <path>]
              quinnie-desktop secret delete --profile <profile-id> [--kind forge|agent] [--config <path>]
            """.trimIndent(),
        )
    }
}

private fun defaultReadSecretInput(prompt: String): String? {
    val console = System.console()
    if (console != null) {
        val chars = console.readPassword("%s", prompt) ?: return null
        return try {
            String(chars)
        } finally {
            chars.fill('\u0000')
        }
    }
    return System.`in`.bufferedReader(Charsets.UTF_8).readLine()
}

fun main(args: Array<String>) {
    val exitCode = runBlocking {
        DesktopCliHandler().execute(args)
    }
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}
