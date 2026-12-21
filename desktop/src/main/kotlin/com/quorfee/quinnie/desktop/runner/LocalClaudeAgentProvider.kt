package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.DecisionReply
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RunLocation
import com.quorfee.quinnie.shared.provider.AgentExecutionResult
import com.quorfee.quinnie.shared.provider.AgentInstruction
import com.quorfee.quinnie.shared.provider.ForgeProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Configuration for invoking the local official Claude Code CLI (`claude`) non-interactively
 * when a project sets `AgentAssignment(AgentKind.CLAUDE, RunLocation.LOCAL)` (R7, ADR-007).
 */
data class LocalClaudeCliConfig(
    val executable: String = DEFAULT_EXECUTABLE,
    val timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
    val modelOverride: String? = null,
) {
    init {
        require(executable.isNotBlank()) { "Claude CLI executable must not be blank" }
        require(timeoutSeconds > 0L) { "timeoutSeconds must be positive" }
    }

    companion object {
        const val DEFAULT_EXECUTABLE: String = "claude"
        const val DEFAULT_TIMEOUT_SECONDS: Long = 900L // 15 minutes
    }
}

data class ParsedClaudeCliOutput(
    val responseText: String,
    val sessionId: String? = null,
    val isError: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Parses `claude -p --output-format json` stdout envelopes:
 * `{ "type": "result", "subtype": "success", "is_error": false, "result": "...", "session_id": "..." }`
 * with clean fallback to `response` or raw stdout on non-JSON output.
 */
object ClaudeCliJsonOutputParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawStdout: String): ParsedClaudeCliOutput {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty()) {
            return ParsedClaudeCliOutput(responseText = "")
        }

        val jsonObject = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return ParsedClaudeCliOutput(responseText = trimmed)

        val resultText = jsonObject["result"]?.asStringOrNull()?.trim()
            ?: jsonObject["response"]?.asStringOrNull()?.trim()
            ?: ""
        val sessionId = jsonObject["session_id"]?.asStringOrNull()
        val subtype = jsonObject["subtype"]?.asStringOrNull()
        val isErrorFlag = (jsonObject["is_error"] as? JsonPrimitive)?.booleanOrNull == true ||
            (subtype != null && subtype.startsWith("error", ignoreCase = true))
        val explicitError = extractError(jsonObject["error"])
        val errorMessage = explicitError ?: if (isErrorFlag) resultText.ifBlank { subtype ?: "Claude CLI reported an error." } else null

        return ParsedClaudeCliOutput(
            responseText = resultText,
            sessionId = sessionId,
            isError = isErrorFlag || explicitError != null,
            errorMessage = errorMessage,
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
 * Local [LocalTriggerableAgentProvider] running the unmodified Claude Code CLI (`claude -p`)
 * against a local repository checkout when a project configures Claude with `runsWhere = local`
 * (R7, ADR-007). Requires zero hosted CI configuration.
 */
class LocalClaudeAgentProvider(
    private val config: LocalClaudeCliConfig = LocalClaudeCliConfig(),
    private val processRunner: ProcessRunner = JvmProcessRunner(),
    private val workspaceResolver: WorkspaceResolver,
    private val forgeProviderLookup: (Project) -> ForgeProvider,
) : LocalTriggerableAgentProvider {

    override val id: String = PROVIDER_ID

    override val kind: AgentKind = AgentKind.CLAUDE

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
        val assignment = project.assignmentFor(AgentKind.CLAUDE)
        require(assignment?.runsWhere != RunLocation.HOSTED_CI) {
            "Project '${project.name}' routes Claude to hosted-ci; local desktop runner must not execute it (R7)."
        }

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

        val parsed = ClaudeCliJsonOutputParser.parse(execution.stdout)
        val failed = execution.timedOut || execution.exitCode != 0 || parsed.isError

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

    internal fun buildCommand(prompt: String): List<String> = buildList {
        add(config.executable)
        add("-p")
        add(prompt)
        add("--output-format")
        add("json")
        config.modelOverride?.takeIf { it.isNotBlank() }?.let { model ->
            add("--model")
            add(model)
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
        parsed: ParsedClaudeCliOutput,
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

    companion object {
        const val PROVIDER_ID: String = "claude-cli-local"
    }
}
