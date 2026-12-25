package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.AgentKind
import com.quorfee.quinnie.shared.model.CommentTarget
import com.quorfee.quinnie.shared.model.Project
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.protocol.OptionsBlockProtocol
import com.quorfee.quinnie.shared.provider.AgentInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPromptBuilderTest {
    @Test
    fun showsAParseableOptionsBlockAddressedToTheAssignedAgent() {
        val repo = RepoRef("github", "Quorfee", "Quinnie")
        val project = Project(id = "p", name = "Quinnie", profileId = "personal", repos = listOf(repo))
        val instruction = AgentInstruction(
            repo = repo,
            target = CommentTarget.IssueTarget(repo, 5),
            prompt = "add a test",
        )

        for (agent in listOf(AgentKind.GEMINI, AgentKind.CLAUDE)) {
            val prompt = AgentPromptBuilder.build(project, instruction, agent)
            assertTrue(prompt.contains("add a test"))
            assertEquals(agent, OptionsBlockProtocol.parseBlocks(prompt).single().agent)
        }
    }
}
