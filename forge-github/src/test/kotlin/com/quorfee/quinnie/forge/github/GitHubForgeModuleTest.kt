package com.quorfee.quinnie.forge.github

import org.junit.Assert.assertEquals
import org.junit.Test

class GitHubForgeModuleTest {
    @Test
    fun forgeIdIsGithub() {
        assertEquals("github", GitHubForgeModule.FORGE_ID)
    }
}
