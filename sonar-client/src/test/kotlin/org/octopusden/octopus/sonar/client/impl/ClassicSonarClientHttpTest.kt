package org.octopusden.octopus.sonar.client.impl

import com.sun.net.httpserver.HttpServer
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.client.SonarUnreadableAnswerException
import org.octopusden.octopus.sonar.client.dto.CeTaskStatus
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ClassicSonarClientHttpTest {
    private val requests = mutableListOf<URI>()
    private var responseStatus = 200
    private var responseBody = "{}"
    private var retryAfter: String? = null

    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                requests += exchange.requestURI
                val body = responseBody.toByteArray()
                retryAfter?.let { exchange.responseHeaders.add("Retry-After", it) }
                exchange.sendResponseHeaders(responseStatus, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

    private val client = clientFor("http://${server.address.hostString}:${server.address.port}")

    private fun clientFor(url: String) =
        ClassicSonarClient(
            object : SonarClientParametersProvider {
                override fun getBaseUrl() = url

                override fun getUsername() = "user"

                override fun getPassword() = "password"

                override fun getConnectTimeoutInMillis() = 1_000L

                override fun getReadTimeoutInMillis() = 1_000L
            },
        )

    @AfterTest
    fun stopServer() = server.stop(0)

    @Test
    fun `getCeTask reads every task status`() {
        CeTaskStatus.entries.forEach { status ->
            responseBody = """{"task":{"id":"task-1","type":"REPORT","status":"$status"}}"""

            val task = client.getCeTask("task-1")

            assertEquals(status, task.status)
            assertNull(task.errorMessage)
        }
        assertEquals("/api/ce/task?id=task-1", requests.first().toString())
    }

    @Test
    fun `getCeTask reads the error message of a failed task`() {
        responseBody = """{"task":{"id":"task-1","status":"FAILED","errorMessage":"Unrecoverable indexing failures"}}"""

        assertEquals("Unrecoverable indexing failures", client.getCeTask("task-1").errorMessage)
    }

    @Test
    fun `getCeTask reads the analysis of a finished task`() {
        responseBody = """{"task":{"id":"task-1","status":"SUCCESS","analysisId":"analysis-1"}}"""

        assertEquals("analysis-1", client.getCeTask("task-1").analysisId)
    }

    @Test
    fun `the gate of an analysis is requested without a project or branch`() {
        responseBody = """{"projectStatus":{"status":"ERROR"}}"""

        assertEquals("ERROR", client.getAnalysisQualityGateStatus("analysis-1").projectStatus.status)
        assertEquals("/api/qualitygates/project_status?analysisId=analysis-1", requests.last().toString())
    }

    @Test
    fun `the latest analysis is the first of the list`() {
        responseBody = """{"paging":{"total":2},"analyses":[{"key":"analysis-2","date":"2026-11-14T06:41:57+0000"}]}"""

        assertEquals("analysis-2", client.getLatestAnalysisId("master", "proj"))
        assertEquals(setOf("branch=master", "project=proj", "ps=1"), queryParameters())
    }

    @Test
    fun `a branch without analyses has no latest one`() {
        responseBody = """{"analyses":[]}"""

        assertNull(client.getLatestAnalysisId("master", "proj"))
    }

    @Test
    fun `getComponent reads the analysis date of a branch`() {
        responseBody = """{"component":{"key":"proj","analysisDate":"2026-11-14T06:41:57+0000"},"ancestors":[]}"""

        assertEquals("2026-11-14T06:41:57+0000", client.getComponent("master", "proj").analysisDate)
        assertEquals(setOf("branch=master", "component=proj"), queryParameters())
    }

    @Test
    fun `getComponent accepts a pull request that has no analysis date`() {
        responseBody = """{"component":{"key":"proj"}}"""

        assertNull(client.getComponent("pull-requests/42", "proj").analysisDate)
        assertEquals(setOf("pullRequest=42", "component=proj"), queryParameters())
    }

    @Test
    fun `a server error means SonarQube is unavailable`() {
        responseStatus = 503

        assertFailsWith<SonarUnavailableException> { client.getCeTask("task-1") }
        assertFailsWith<SonarUnavailableException> { client.getQualityGateStatus("master", "proj") }
    }

    @Test
    fun `a refused connection means SonarQube is unavailable`() {
        server.stop(0)

        assertFailsWith<SonarUnavailableException> { client.getCeTask("task-1") }
    }

    @Test
    fun `an answer that stalls halfway means SonarQube is unavailable`() {
        val clientGaveUp = CountDownLatch(1)
        server.createContext("/api/ce/task") { exchange ->
            exchange.sendResponseHeaders(200, 1_000)
            exchange.responseBody.write("""{"task":""".toByteArray())
            exchange.responseBody.flush()
            clientGaveUp.await(10, TimeUnit.SECONDS)
            exchange.close()
        }

        try {
            assertFailsWith<SonarUnavailableException> { client.getCeTask("task-1") }
        } finally {
            clientGaveUp.countDown()
        }
    }

    @Test
    fun `a client error keeps its HTTP status`() {
        listOf(401, 403, 404).forEach { status ->
            responseStatus = status

            assertEquals(status, assertFailsWith<SonarRequestRejectedException> { client.getCeTask("task-1") }.status)
        }
    }

    @Test
    fun `a client error that names a retry time is still a rejected request`() {
        responseStatus = 429
        retryAfter = "0"

        assertEquals(429, assertFailsWith<SonarRequestRejectedException> { client.getCeTask("task-1") }.status)
        assertEquals(429, assertFailsWith<SonarRequestRejectedException> { client.getQualityGateStatus("master", "proj") }.status)
    }

    @Test
    fun `a server error that names a retry time means SonarQube is unavailable`() {
        responseStatus = 503
        retryAfter = "0"

        assertFailsWith<SonarUnavailableException> { client.getCeTask("task-1") }
    }

    @Test
    fun `an answer that is not the expected JSON is unreadable`() {
        listOf("<html></html>", """{"task":{"id":"task-1","status":"NEW_STATUS"}}""", "{}", "").forEach { answer ->
            responseBody = answer

            assertFailsWith<SonarUnreadableAnswerException>("answer: '$answer'") { client.getCeTask("task-1") }
        }
    }

    private fun queryParameters() =
        requests
            .last()
            .query
            .split("&")
            .toSet()
}
