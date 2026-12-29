package org.octopusden.octopus.sonar.resolver.report

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.octopusden.octopus.sonar.client.SonarClient
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.client.SonarUnreadableAnswerException
import org.octopusden.octopus.sonar.client.dto.CeTaskDTO
import org.octopusden.octopus.sonar.client.dto.CeTaskStatus
import org.octopusden.octopus.sonar.client.dto.ComponentDTO
import org.octopusden.octopus.sonar.client.dto.ComponentMeasuresDTO
import org.octopusden.octopus.sonar.client.dto.HotspotsResponseDTO
import org.octopusden.octopus.sonar.client.dto.IssuesResponseDTO
import org.octopusden.octopus.sonar.client.dto.MeasuresResponseDTO
import org.octopusden.octopus.sonar.client.dto.PagingDTO
import org.octopusden.octopus.sonar.client.dto.QualityGateProjectStatusDTO
import org.octopusden.octopus.sonar.client.dto.QualityGateResponseDTO
import java.io.IOException
import java.time.Duration
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SonarReportWorkflowTest {
    private val workDir = createTempDirectory("sonar-report-workflow")
    private val outputDir = workDir.resolve("sonar-report").toFile()
    private val sonarClient = mockk<SonarClient>()
    private val output = mutableListOf<String>()

    private val unavailable = SonarUnavailableException(IOException("refused"))

    @AfterTest
    fun cleanUp() {
        workDir.toFile().deleteRecursively()
    }

    private fun scannerRan() {
        val scannerDir = workDir.resolve("build/sonar").createDirectories()
        scannerDir.resolve("report-task.txt").writeText("projectKey=proj\nceTaskId=task-1")
    }

    private fun taskEndsAs(status: CeTaskStatus) {
        scannerRan()
        every { sonarClient.getCeTask("task-1") } returns CeTaskDTO("task-1", status, "server error")
    }

    private fun branchHas(
        newIssues: Int = 0,
        gate: String = "OK",
    ) {
        val noIssues = IssuesResponseDTO(PagingDTO(1, 500, 0), 0, emptyList())
        every { sonarClient.getQualityGateStatus(any(), any()) } returns QualityGateResponseDTO(QualityGateProjectStatusDTO(gate))
        every { sonarClient.getMeasures(any(), any(), any()) } returns
            MeasuresResponseDTO(ComponentMeasuresDTO("proj", "proj", emptyList()))
        every { sonarClient.searchIssues(any(), any(), any(), any(), any(), null) } returns noIssues
        every { sonarClient.searchIssues(any(), any(), any(), any(), any(), true) } returns
            noIssues.copy(paging = PagingDTO(1, 1, newIssues))
        every { sonarClient.searchHotspots(any(), any(), any(), any(), any()) } returns
            HotspotsResponseDTO(PagingDTO(1, 500, 0), emptyList())
        every { sonarClient.getComponent(any(), any()) } returns ComponentDTO("proj", "2026-11-13T10:00:00+0000")
    }

    private fun run(sourceBranch: String = "master") =
        SonarReportWorkflow(
            request =
                SonarReportRequest(
                    projectKey = "proj",
                    projectName = "PS/my-service:module",
                    sourceBranch = sourceBranch,
                    targetBranch = "master",
                    componentName = "my-service",
                    componentVersion = "1.0.0",
                    serverUrl = "https://sonar.example.com",
                    outputDir = outputDir,
                ),
            sonarClient = sonarClient,
            taskFileLocator = ReportTaskFileLocator(workDir),
            taskWaiter = CeTaskWaiter(sonarClient, Duration.ZERO, Duration.ofSeconds(1)),
            qualityGateChecker = QualityGateChecker(sonarClient, maxRetries = 0, retryDelaySeconds = 0),
            echo = output::add,
        ).run()

    private fun report() = outputDir.resolve("my-service-1.0.0-sast-report.html")

    private fun statuses() = output.filter { it.startsWith("##teamcity[") }

    @Test
    fun `a processed analysis drives the build status and the report`() {
        taskEndsAs(CeTaskStatus.SUCCESS)
        branchHas(gate = "ERROR")

        run()

        assertContains(statuses().single(), "buildProblem")
        assertFalse(report().readText().contains("stale-analysis-notice"))
        assertEquals("SAST report generated: ${report().absolutePath}", output.last())
    }

    @Test
    fun `an unprocessed analysis warns and never lets the previous gate fail the build`() {
        taskEndsAs(CeTaskStatus.FAILED)
        branchHas(gate = "ERROR")

        run()

        assertEquals(
            listOf("##teamcity[buildStatus text='Warning: SonarQube did not process the analysis (FAILED)']"),
            statuses(),
        )
        assertContains(report().readText(), "previous analysis of 2026-11-13T10:00:00+0000")
    }

    @Test
    fun `an unprocessed first analysis has no report`() {
        taskEndsAs(CeTaskStatus.FAILED)
        every { sonarClient.getComponent(any(), any()) } returns ComponentDTO("proj", null)

        run()

        assertContains(statuses().single(), "did not process the analysis")
        assertFalse(report().exists())
    }

    @Test
    fun `an unprocessed analysis of an unknown branch has no report`() {
        taskEndsAs(CeTaskStatus.CANCELED)
        every { sonarClient.getComponent(any(), any()) } throws SonarRequestRejectedException(404, IOException("not found"))

        run()

        assertContains(statuses().single(), "CANCELED")
        assertFalse(report().exists())
        assertEquals("Skipping report generation: no earlier analysis of master could be read", output.last())
    }

    @Test
    fun `an unprocessed analysis of a feature branch only warns`() {
        taskEndsAs(CeTaskStatus.FAILED)

        run(sourceBranch = "feature/x")

        assertContains(statuses().single(), "did not process the analysis")
        assertFalse(report().exists())
    }

    @Test
    fun `without a task file the gate still drives the build status`() {
        branchHas(gate = "ERROR")

        run()

        assertContains(statuses().single(), "buildProblem")
        assertTrue(report().exists())
        verify(exactly = 0) { sonarClient.getCeTask(any()) }
    }

    @Test
    fun `a rejected task request keeps the gate check`() {
        scannerRan()
        branchHas(gate = "ERROR")
        every { sonarClient.getCeTask(any()) } throws SonarRequestRejectedException(403, IOException("forbidden"))

        run()

        assertContains(statuses().single(), "buildProblem")
    }

    @Test
    fun `an unreadable task answer keeps the gate check`() {
        scannerRan()
        branchHas(gate = "ERROR")
        every { sonarClient.getCeTask(any()) } throws SonarUnreadableAnswerException(IOException("not JSON"))

        run()

        assertContains(statuses().single(), "buildProblem")
    }

    @Test
    fun `an unreadable gate answer fails the run`() {
        every { sonarClient.getQualityGateStatus(any(), any()) } throws SonarUnreadableAnswerException(IOException("not JSON"))

        assertFailsWith<SonarUnreadableAnswerException> { run() }
    }

    @Test
    fun `an unavailable server warns without a report`() {
        every { sonarClient.getQualityGateStatus(any(), any()) } throws unavailable

        run()

        assertEquals(listOf("##teamcity[buildStatus text='Warning: SonarQube is unavailable, no report was generated']"), statuses())
        assertFalse(report().exists())
    }

    @Test
    fun `an outage during the whole wait ends the run without further requests`() {
        scannerRan()
        every { sonarClient.getCeTask(any()) } throws unavailable

        run()

        assertEquals(listOf("##teamcity[buildStatus text='Warning: SonarQube is unavailable, no report was generated']"), statuses())
        assertFalse(report().exists())
        verify(exactly = 0) { sonarClient.getQualityGateStatus(any(), any()) }
        verify(exactly = 0) { sonarClient.getComponent(any(), any()) }
    }

    @Test
    fun `an outage after the gate result keeps that result`() {
        branchHas(newIssues = 3)
        every { sonarClient.searchHotspots(any(), any(), any(), any(), any()) } throws unavailable

        run()

        assertContains(statuses().single(), "3 new SAST issues found")
        assertFalse(report().exists())
    }

    @Test
    fun `an outage right after a failed gate still fails the build`() {
        branchHas(gate = "ERROR")
        every { sonarClient.searchIssues(any(), any(), any(), any(), any(), any()) } throws unavailable
        every { sonarClient.getMeasures(any(), any(), any()) } throws unavailable

        run()

        assertContains(statuses().single(), "buildProblem")
        assertFalse(report().exists())
    }

    @Test
    fun `an outage after a passed gate still explains the missing report`() {
        branchHas()
        every { sonarClient.searchHotspots(any(), any(), any(), any(), any()) } throws unavailable

        run()

        assertContains(statuses().single(), "no report was generated")
    }

    @Test
    fun `an outage after an unprocessed analysis keeps its warning`() {
        taskEndsAs(CeTaskStatus.FAILED)
        every { sonarClient.getComponent(any(), any()) } throws unavailable

        run()

        assertContains(statuses().single(), "did not process the analysis")
        assertFalse(report().exists())
    }

    @Test
    fun `wrong credentials fail the run`() {
        every { sonarClient.getQualityGateStatus(any(), any()) } throws SonarRequestRejectedException(401, IOException("unauthorized"))

        assertFailsWith<SonarRequestRejectedException> { run() }
    }
}
