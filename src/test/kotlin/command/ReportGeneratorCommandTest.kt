package org.octopusden.octopus.sonar.command

import com.github.ajalt.clikt.testing.test
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class ReportGeneratorCommandTest {
    private val workDir = createTempDirectory("report-command")
    private val requestedTasks = mutableListOf<String>()

    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/api/ce/task") { exchange ->
                val id = exchange.requestURI.query.removePrefix("id=")
                requestedTasks += id
                val body = """{"task":{"id":"$id","status":"${if (id == "pending") "PENDING" else "FAILED"}"}}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

    @AfterTest
    fun cleanUp() {
        server.stop(0)
        workDir.toFile().deleteRecursively()
    }

    private fun taskFile(
        location: String,
        ceTaskId: String,
    ) = workDir.resolve(location).also {
        it.parent.createDirectories()
        it.writeText("projectKey=proj\nceTaskId=$ceTaskId")
    }

    private fun run(vararg options: String) =
        ReportGeneratorCommand(environment = { "test" }).test(
            listOf(
                "--sonar-server-url=http://${server.address.hostString}:${server.address.port}",
                "--component-name=my-service",
                "--component-version=1.0.0",
                "--sonar-project-key=proj",
                "--sonar-project-name=PS/my-service",
                "--sonar-source-branch=feature/x",
                "--sonar-target-branch=master",
                "--work-dir=$workDir",
                *options,
            ),
        )

    @Test
    fun `reads the task file under the work directory`() {
        taskFile("build/sonar/report-task.txt", "from-work-dir")

        assertContains(run().stdout, "did not process the analysis (FAILED)")
        assertEquals(listOf("from-work-dir"), requestedTasks)
    }

    @Test
    fun `an explicit task file replaces the search and a blank one does not`() {
        taskFile("build/sonar/report-task.txt", "default")
        val explicit = taskFile("module/report-task.txt", "explicit")

        run("--report-task-file=$explicit")
        run("--report-task-file=")

        assertEquals(listOf("explicit", "default"), requestedTasks)
    }

    @Test
    fun `the wait can be shortened`() {
        taskFile("build/sonar/report-task.txt", "pending")

        val result = run("--ce-task-timeout-seconds=1", "--ce-task-poll-interval-seconds=1")

        assertContains(result.stdout, "timed out after 1 s")
    }

    @Test
    fun `a poll interval of zero is refused`() {
        val result = run("--ce-task-poll-interval-seconds=0")

        assertEquals(1, result.statusCode)
        assertContains(result.stderr, "--ce-task-poll-interval-seconds")
    }
}
