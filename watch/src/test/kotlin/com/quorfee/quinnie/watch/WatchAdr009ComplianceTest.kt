package com.quorfee.quinnie.watch

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static compliance guard enforcing ADR-009, R1, and R4 across all `:watch` main sources:
 * - Zero free-text input fields (`TextField`, `BasicTextField`, `OutlinedTextField`, `EditText`)
 * - Zero PR approve or merge actions (`ReviewVerdict`, `ForgeProvider`)
 */
class WatchAdr009ComplianceTest {

    @Test
    fun watchMainSourcesContainNoTextInputsOrApproveActions() {
        val watchSrcDir = File("src/main/kotlin")
        assertTrue("Expected watch main sources directory at ${watchSrcDir.absolutePath}", watchSrcDir.isDirectory)

        val forbiddenPatterns = listOf(
            "TextField",
            "BasicTextField",
            "OutlinedTextField",
            "EditText",
            "ReviewVerdict",
            "ForgeProvider",
            "GitHubForgeProvider",
        )

        val violations = mutableListOf<String>()
        watchSrcDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val content = file.readText()
                forbiddenPatterns.forEach { token ->
                    if (content.contains(token)) {
                        violations += "${file.path} contains forbidden symbol '$token'"
                    }
                }
            }

        assertTrue("ADR-009 / ADR-012 violations found:\n${violations.joinToString("\n")}", violations.isEmpty())
    }
}
