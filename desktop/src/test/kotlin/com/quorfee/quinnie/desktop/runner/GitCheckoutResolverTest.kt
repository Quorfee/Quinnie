package com.quorfee.quinnie.desktop.runner

import com.quorfee.quinnie.shared.model.RepoRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GitCheckoutResolverTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val quinnie = RepoRef("github", "Quorfee", "Quinnie")

    private fun checkout(path: String, remote: String): File =
        temp.root.resolve(path).apply {
            mkdirs()
            git(this, "init", "-q")
            git(this, "remote", "add", "origin", remote)
        }

    private fun git(dir: File, vararg args: String) {
        val exit = ProcessBuilder("git", *args).directory(dir).inheritIO().start().waitFor()
        assertEquals(0, exit)
    }

    @Test
    fun findsCheckoutByHttpsOrSshRemote() {
        val https = checkout("Quinnie", "https://github.com/quorfee/quinnie.git")
        val ssh = checkout("Quorfee/Other", "git@github.com:Quorfee/Other.git")
        val resolver = GitCheckoutResolver(temp.root)

        assertEquals(https, resolver.resolveCheckout(quinnie))
        assertEquals(ssh, resolver.resolveCheckout(quinnie.copy(name = "Other")))
    }

    @Test
    fun neverFallsBackToADifferentRepoAtTheWorkspaceRoot() {
        val root = checkout("root", "https://github.com/Quorfee/Quinnie")
        val resolver = GitCheckoutResolver(root)

        assertEquals(root, resolver.resolveCheckout(quinnie))
        assertNull(resolver.resolveCheckout(quinnie.copy(name = "Other")))
        assertNull(resolver.resolveCheckout(quinnie.copy(owner = "NotQuorfee")))
    }

    @Test
    fun skipsSameNamedDirectoryOfAnotherOwner() {
        checkout("Quinnie", "https://github.com/someone-else/Quinnie.git")

        assertNull(GitCheckoutResolver(temp.root).resolveCheckout(quinnie))
    }
}
