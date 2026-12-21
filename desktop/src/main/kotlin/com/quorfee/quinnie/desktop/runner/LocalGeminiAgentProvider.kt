package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.provider.AgentExecutionResult
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.AgentProvider
import com.quorfee.quinnie.shared.provider.ForgeProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Supported unmodified official Google CLI backends for local execution (ADR-013, docs/LOCAL-AGENT-CLI.md):
 * - [ANTIGRAVITY_AGY]: Official `agy` CLI (default for personal Google AI Pro subscriptions since June 18, 2026).
 * - [GEMINI_CLI]: Official `gemini` CLI (for `GEMINI_API_KEY`, Vertex AI, or enterprise Code Assist accounts).
 */
enum class GoogleCliBackend(
    val defaultExecutable: String,
) {
    ANTIGRAVITY_AGY("agy"),
    GEMINI_CLI("gemini"),
}

data class LocalCliConfig(
    val backend: GoogleCliBackend = GoogleCliBackend.ANTIGRAVITY_AGY,
    val executableOverride: String? = null,
    val timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
    val enableSandbox: Boolean = true,
    val modelOverride: String? = null,
) {
    val executable: String
        get() = executableOverride?.takeIf { it.isNotBlank() } ?: backend.defaultExecutable

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS: Long = 900L // 15 minutes
    }
}

data class ParsedCliOutput(
    val responseText: String,
    val conversationId: String? = null,
    val status: String? = null,
    val errorMessage: String? = null,
)

/**
 * Parses `--output-format json` stdout envelopes from both `agy` and `gemini` CLIs
 * (see `docs/LOCAL-AGENT-CLI.md`), falling back cleanly to raw stdout if non-JSON.
 */
object CliJsonOutputParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawStdout: String): ParsedCliOutput {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty()) {
            return ParsedCliOutput(responseText = "")
        }

        val jsonObject = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return ParsedCliOutput(responseText = trimmed)

        val response = jsonObject["response"]?.asStringOrNull()?.trim().orEmpty()
        val conversationId = jsonObject["conversation_id"]?.asStringOrNull()
            ?: jsonObject["session_id"]?.asStringOrNull()
        val status = jsonObject["status"]?.asStringOrNull()
        val error = extractError(jsonObject["error"])

        return ParsedCliOutput(
            responseText = response,
            conversationId = conversationId,
            status = status,
            errorMessage = error,
        )
    }

    private fun extractError(element: JsonElement?): String? {
        if (element == null) return null
        return when (element) {
            is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> element["message"]?.asStringOrNull()
                ?: element["error"]?.asStringOrNull()
                ?: element.toString()
            else -> element.toString()
        }
    }

    private fun JsonElement.asStringOrNull(): String? =
        (this as? JsonPrimitive)?.contentOrNull
}

/**
 * Resolves a local git checkout directory on the desktop machine for a given [RepoRef].
 */
fun interface WorkspaceResolver {
    fun resolveCheckout(repo: RepoRef): File?
}

/**
 * Local [AgentProvider] driving unmodified `agy` (Antigravity CLI) or `gemini` (Gemini CLI)
 * in headless JSON mode against a local repository checkout, then posting the result back
 * to the forge via [ForgeProvider] (R6, ADR-007, ADR-013).
 *
 * Strictly obeys Dec 2026 ToS guardrails:
 * - Never reads, extracts, stores, or forwards Google/Antigravity OAuth tokens.
 * - Delegates full workspace turns to the official unmodified CLI binary.
 */
class LocalGeminiAgentProvider(
    private val config: LocalCliConfig = LocalCliConfig(),
    private val processRunner: ProcessRunner = JvmProcessRunner(),
    private val workspaceResolver: WorkspaceResolver,
    private val forgeProviderLookup: (Project) -> ForgeProvider,
    override val kind: AgentKind = AgentKind.GEMINI,
) : LocalTriggerableAgentProvider {

    override val id: String = when (config.backend) {
        GoogleCliBackend.ANTIGRAVITY_AGY -> "agy-cli-local"
        GoogleCliBackend.GEMINI_CLI -> "gemini-cli-local"
    }

    override val runsWhere: RunLocation = RunLocation.LOCAL

    override suspend fun request(
        project: Project,
        instruction: AgentInstruction,
    ): AgentExecutionResult = executeWithTrigger(
        project = project,
        instruction = instruction,
        triggerCommentId = null,
    )

    override suspend fun executeWithTrigger(
        project: Project,
        instruction: AgentInstruction,
        triggerCommentId: String?,
    ): AgentExecutionResult {
        val checkoutDir = workspaceResolver.resolveCheckout(instruction.repo)
            ?: throw IllegalStateException(
                "No local checkout configured for repository '${instruction.repo.fullName}'.",
            )
        require(checkoutDir.isDirectory) {
            "Configured checkout directory does not exist: ${checkoutDir.absolutePath}"
        }

        val fullPrompt = buildPrompt(project, instruction)
        val command = buildCommand(fullPrompt)
        val execution = processRunner.run(
            command = command,
            workingDirectory = checkoutDir,
            timeoutSeconds = config.timeoutSeconds,
        )

        val parsed = CliJsonOutputParser.parse(execution.stdout)
        val failed = execution.timedOut ||
            execution.exitCode != 0 ||
            parsed.status.equals("ERROR", ignoreCase = true) ||
            parsed.errorMessage != null

        val replyBody = if (failed) {
            formatFailureComment(execution, parsed, triggerCommentId)
        } else {
            val responseContent = parsed.responseText.ifBlank {
                "Completed turn with no textual response."
            }
            appendRunMarker(responseContent, triggerCommentId)
        }

        val forge = forgeProviderLookup(project)
        val postedComment = forge.comment(instruction.target, replyBody)
        val summary = if (failed) {
            "Local ${config.executable} run failed (exit=${execution.exitCode}, timedOut=${execution.timedOut})"
        } else {
            parsed.responseText.lineSequence().firstOrNull { it.isNotBlank() }?.take(140)
                ?: "Completed local ${config.executable} turn."
        }

        return AgentExecutionResult(
            summary = summary,
            postedComment = postedComment,
        )
    }

    internal fun buildCommand(prompt: String): List<String> = when (config.backend) {
        GoogleCliBackend.ANTIGRAVITY_AGY -> buildList {
            add(config.executable)
            add("-p")
            add(prompt)
            add("--output-format")
            add("json")
            add("--print-timeout")
            add("${config.timeoutSeconds}s")
            if (config.enableSandbox) {
                add("--sandbox")
            }
            config.modelOverride?.takeIf { it.isNotBlank() }?.let { model ->
                add("--model")
                add(model)
            }
        }

        GoogleCliBackend.GEMINI_CLI -> buildList {
            add(config.executable)
            add("-p")
            add(prompt)
            add("--output-format")
            add("json")
            config.modelOverride?.takeIf { it.isNotBlank() }?.let { model ->
                add("-m")
                add(model)
            }
        }
    }

    private fun buildPrompt(project: Project, instruction: AgentInstruction): String {
        val targetLabel = when (val t = instruction.target) {
            is CommentTarget.IssueTarget -> "issue #${t.number}"
            is CommentTarget.PullRequestTarget -> "pull request #${t.number}"
        }
        val replyContext = when (val reply = instruction.reply) {
            is DecisionReply.SelectedOption ->
                "User selected option ${reply.optionKey} for decision '${reply.decisionId}'."
            is DecisionReply.VoiceTranscript ->
                "User replied to decision '${reply.decisionId}': ${reply.transcript}"
            null -> null
        }

        return buildString {
            appendLine("You are working on project '${project.name}' (${instruction.repo.fullName}, $targetLabel).")
            if (replyContext != null) {
                appendLine(replyContext)
            }
            appendLine()
            appendLine("Request from forge comment:")
            appendLine(instruction.prompt.trim())
            appendLine()
            appendLine(
                "Return a concise status update suitable for posting as a forge comment. " +
                    "If you need the user to choose next steps, include a valid fenced " +
                    "`companion-options` JSON block (see docs/OPTIONS-BLOCK.md).",
            )
        }.trim()
    }

    private fun formatFailureComment(
        execution: ProcessExecutionResult,
        parsed: ParsedCliOutput,
        triggerCommentId: String?,
    ): String {
        val reason = when {
            execution.timedOut -> "Timed out after ${config.timeoutSeconds}s."
            !parsed.errorMessage.isNullOrBlank() -> parsed.errorMessage
            execution.stderr.isNotBlank() -> execution.stderr.trim().take(600)
            else -> "Process exited with code ${execution.exitCode}."
        }
        val body = "Local `${config.executable}` run could not complete: $reason"
        return appendRunMarker(body, triggerCommentId)
    }

    private fun appendRunMarker(body: String, triggerCommentId: String?): String {
        if (triggerCommentId.isNullOrBlank()) return body
        val marker = ForgeRequestDetector.formatRunMarker(
            triggerCommentId = triggerCommentId,
            agent = kind,
        )
        return "$body\n$marker"
    }
}
