package com.quorfee.quinnie.forge.github

import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.RunnerOs
import com.quorfee.quinnie.shared.model.WorkflowCost
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/**
 * Classifies GitHub Actions workflow files by parsing job `runs-on:` definitions (R5, ADR-010).
 *
 * Uses SnakeYAML's [SafeConstructor] so untrusted target-repo YAML can never instantiate
 * arbitrary JVM classes.
 *
 * Classification policy:
 * - Explicit `self-hosted` runner -> [CostClass.LOW] (`selfHosted = true`)
 * - Standard GitHub-hosted Linux (`ubuntu-latest`, `ubuntu-24.04`, `ubuntu-22.04`, `ubuntu-20.04`,
 *   `ubuntu-slim`, standard ARM variants) -> [RunnerOs.LINUX], [CostClass.LOW]
 * - macOS, Windows, larger Linux runners (e.g. `*-cores`, `*-xl`, `*-large`, `gpu`, or custom
 *   runner `group:`), dynamic expressions (`${{ ... }}`), reusable workflows (`uses:`), or
 *   malformed YAML -> [CostClass.HIGH] (conservative default requiring phone confirmation)
 */
object GitHubWorkflowCostClassifier {

    private val expressionRegex = Regex("""\$\{\{.*}}""")
    private val largerRunnerRegex = Regex("""(?i)(-\d+-cores?\b|\b(large|larger|xl|xxl|gpu|highmem)\b)""")

    fun classify(workflowName: String, yamlContent: String): List<WorkflowCost> {
        require(workflowName.isNotBlank()) { "workflowName must not be blank" }
        if (yamlContent.isBlank()) return emptyList()

        val root = try {
            val options = LoaderOptions().apply {
                isAllowDuplicateKeys = false
                maxAliasesForCollections = 25
            }
            Yaml(SafeConstructor(options)).load<Any?>(yamlContent)
        } catch (_: Exception) {
            return listOf(
                WorkflowCost(
                    workflow = workflowName,
                    runnerLabel = "unparseable-workflow",
                    runnerOs = RunnerOs.UNKNOWN,
                    costClass = CostClass.HIGH,
                ),
            )
        }

        if (root == null) return emptyList()
        val rootMap = root as? Map<*, *> ?: return listOf(
            WorkflowCost(
                workflow = workflowName,
                runnerLabel = "unparseable-workflow",
                runnerOs = RunnerOs.UNKNOWN,
                costClass = CostClass.HIGH,
            ),
        )

        val jobs = rootMap["jobs"] as? Map<*, *> ?: return emptyList()
        val results = mutableListOf<WorkflowCost>()

        for ((jobKey, jobValue) in jobs) {
            val jobMap = jobValue as? Map<*, *> ?: continue
            val jobLabelPrefix = jobKey?.toString()?.takeIf { it.isNotBlank() }

            val runsOn = jobMap["runs-on"]
            val uses = jobMap["uses"]?.toString()?.trim()

            when {
                runsOn != null -> {
                    results += classifyRunsOn(workflowName, runsOn)
                }
                !uses.isNullOrBlank() -> {
                    // Reusable workflow hides its own runs-on; conservatively require confirmation
                    results += WorkflowCost(
                        workflow = workflowName,
                        runnerLabel = "uses:$uses",
                        runnerOs = RunnerOs.UNKNOWN,
                        costClass = CostClass.HIGH,
                    )
                }
                jobLabelPrefix != null -> {
                    results += WorkflowCost(
                        workflow = workflowName,
                        runnerLabel = "$jobLabelPrefix:unknown-runner",
                        runnerOs = RunnerOs.UNKNOWN,
                        costClass = CostClass.HIGH,
                    )
                }
            }
        }

        return results
    }

    private fun classifyRunsOn(workflowName: String, runsOn: Any): WorkflowCost {
        var hasCustomGroup = false
        val labels = mutableListOf<String>()

        when (runsOn) {
            is String -> labels += runsOn.trim()
            is Iterable<*> -> runsOn.mapNotNullTo(labels) { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            is Map<*, *> -> {
                val group = runsOn["group"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (group != null) {
                    hasCustomGroup = true
                    labels += "group:$group"
                }
                when (val mapLabels = runsOn["labels"]) {
                    is String -> labels += mapLabels.trim()
                    is Iterable<*> -> mapLabels.mapNotNullTo(labels) { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                }
            }
            else -> labels += runsOn.toString().trim()
        }

        val cleanedLabels = labels.filter { it.isNotEmpty() }
        if (cleanedLabels.isEmpty()) {
            return WorkflowCost(
                workflow = workflowName,
                runnerLabel = "unknown",
                runnerOs = RunnerOs.UNKNOWN,
                costClass = CostClass.HIGH,
            )
        }

        val runnerLabel = cleanedLabels.joinToString(", ")
        val isSelfHosted = cleanedLabels.any { it.equals("self-hosted", ignoreCase = true) }
        val hasDynamicExpression = cleanedLabels.any { expressionRegex.containsMatchIn(it) }
        val runnerOs = detectRunnerOs(cleanedLabels)
        val isLargerRunner = hasCustomGroup || cleanedLabels.any { largerRunnerRegex.containsMatchIn(it) }

        val costClass = when {
            isSelfHosted -> CostClass.LOW
            hasDynamicExpression -> CostClass.HIGH
            runnerOs == RunnerOs.MACOS || runnerOs == RunnerOs.WINDOWS || runnerOs == RunnerOs.UNKNOWN -> CostClass.HIGH
            isLargerRunner -> CostClass.HIGH
            else -> CostClass.LOW
        }

        return WorkflowCost(
            workflow = workflowName,
            runnerLabel = runnerLabel,
            runnerOs = runnerOs,
            costClass = costClass,
            selfHosted = isSelfHosted,
        )
    }

    private fun detectRunnerOs(labels: List<String>): RunnerOs {
        val joined = labels.joinToString(" ").lowercase()
        return when {
            expressionRegex.containsMatchIn(joined) -> RunnerOs.UNKNOWN
            joined.contains("macos") || joined.contains("osx") -> RunnerOs.MACOS
            joined.contains("windows") -> RunnerOs.WINDOWS
            joined.contains("ubuntu") || joined.contains("linux") -> RunnerOs.LINUX
            else -> RunnerOs.UNKNOWN
        }
    }
}
