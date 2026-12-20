package com.quorfee.quinnie.forge.github

import com.quorfee.quinnie.shared.model.CostClass
import com.quorfee.quinnie.shared.model.RepoRef
import com.quorfee.quinnie.shared.model.RunnerOs
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GitHubWorkflowCostClassifierTest {

    @Test
    fun classifiesStandardLinuxAsLowAndMacOsWindowsAsHigh() {
        val yaml = """
            name: Multi-OS
            on: pull_request
            jobs:
              linux_job:
                runs-on: ubuntu-latest
                steps: []
              mac_job:
                runs-on: macos-14
                steps: []
              win_job:
                runs-on: windows-latest
                steps: []
        """.trimIndent()

        val costs = GitHubWorkflowCostClassifier.classify("multi.yml", yaml)
        assertEquals(3, costs.size)

        assertEquals("ubuntu-latest", costs[0].runnerLabel)
        assertEquals(RunnerOs.LINUX, costs[0].runnerOs)
        assertEquals(CostClass.LOW, costs[0].costClass)
        assertFalse(costs[0].selfHosted)

        assertEquals("macos-14", costs[1].runnerLabel)
        assertEquals(RunnerOs.MACOS, costs[1].runnerOs)
        assertEquals(CostClass.HIGH, costs[1].costClass)

        assertEquals("windows-latest", costs[2].runnerLabel)
        assertEquals(RunnerOs.WINDOWS, costs[2].runnerOs)
        assertEquals(CostClass.HIGH, costs[2].costClass)
    }

    @Test
    fun classifiesLargerRunnersGroupsAndMatrixExpressionsAsHigh() {
        val yaml = """
            jobs:
              big_linux:
                runs-on: ubuntu-24.04-8-cores
              group_job:
                runs-on:
                  group: larger-runners
                  labels: ubuntu-latest
              matrix_job:
                runs-on: ${'$'}{{ matrix.os }}
              reusable_job:
                uses: ./.github/workflows/release-mac.yml
        """.trimIndent()

        val costs = GitHubWorkflowCostClassifier.classify("expensive.yml", yaml)
        assertEquals(4, costs.size)

        assertEquals(RunnerOs.LINUX, costs[0].runnerOs)
        assertEquals(CostClass.HIGH, costs[0].costClass)

        assertEquals(RunnerOs.LINUX, costs[1].runnerOs)
        assertEquals(CostClass.HIGH, costs[1].costClass)
        assertTrue(costs[1].runnerLabel.contains("group:larger-runners"))

        assertEquals(RunnerOs.UNKNOWN, costs[2].runnerOs)
        assertEquals(CostClass.HIGH, costs[2].costClass)

        assertEquals(RunnerOs.UNKNOWN, costs[3].runnerOs)
        assertEquals(CostClass.HIGH, costs[3].costClass)
        assertTrue(costs[3].runnerLabel.startsWith("uses:"))
    }

    @Test
    fun classifiesSelfHostedRunnersAsLowWithSelfHostedFlag() {
        val yaml = """
            jobs:
              own_mac:
                runs-on: [self-hosted, macOS, ARM64]
              own_linux:
                runs-on:
                  - self-hosted
                  - linux
        """.trimIndent()

        val costs = GitHubWorkflowCostClassifier.classify("self-hosted.yml", yaml)
        assertEquals(2, costs.size)

        assertEquals(RunnerOs.MACOS, costs[0].runnerOs)
        assertEquals(CostClass.LOW, costs[0].costClass)
        assertTrue(costs[0].selfHosted)

        assertEquals(RunnerOs.LINUX, costs[1].runnerOs)
        assertEquals(CostClass.LOW, costs[1].costClass)
        assertTrue(costs[1].selfHosted)
    }

    @Test
    fun handlesMalformedAndEmptyYamlSafely() {
        val emptyCosts = GitHubWorkflowCostClassifier.classify("empty.yml", "   \n# comment only\n")
        assertTrue(emptyCosts.isEmpty())

        val malformed = GitHubWorkflowCostClassifier.classify("broken.yml", "jobs:\n  build: [unclosed")
        assertEquals(1, malformed.size)
        assertEquals(RunnerOs.UNKNOWN, malformed.single().runnerOs)
        assertEquals(CostClass.HIGH, malformed.single().costClass)
    }

    @Test
    fun gitHubForgeProviderUsesWorkflowCostClassifierByDefault() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val yaml = """
                jobs:
                  ci:
                    runs-on: ubuntu-latest
                  ios:
                    runs-on: macos-15
            """.trimIndent()
            val b64 = Base64.getEncoder().encodeToString(yaml.toByteArray())
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""[{"name":"release.yml","path":".github/workflows/release.yml","type":"file"}]"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"name":"release.yml","path":".github/workflows/release.yml","type":"file","encoding":"base64","content":"$b64"}"""),
            )

            val provider = GitHubForgeProvider(
                tokenProvider = { "token" },
                baseUrl = server.url("/").toString(),
            )
            val costs = provider.workflowCostProfile(RepoRef("github", "Quorfee", "Quinnie"))

            assertEquals(2, costs.size)
            assertEquals(CostClass.LOW, costs[0].costClass)
            assertEquals(CostClass.HIGH, costs[1].costClass)
            assertEquals(RunnerOs.MACOS, costs[1].runnerOs)
        } finally {
            server.shutdown()
        }
    }
}
