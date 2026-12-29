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
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CeTaskWaiterTest {
    private class FakeClock : Clock() {
        var now: Instant = Instant.EPOCH

        override fun instant() = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId) = this
    }

    private val sonarClient = mockk<SonarClient>()
    private val clock = FakeClock()
    private val sleeps = mutableListOf<Duration>()

    private val waiter =
        CeTaskWaiter(
            sonarClient = sonarClient,
            timeout = Duration.ofSeconds(12),
            pollInterval = Duration.ofSeconds(5),
            clock = clock,
            sleep = {
                sleeps += it
                clock.now += it
            },
        )

    private fun await() = waiter.await(ReportTask("task-1", "https://sonar.example.com/task-1", "proj"))

    private fun task(
        status: CeTaskStatus,
        errorMessage: String? = null,
    ) = CeTaskDTO("task-1", status, errorMessage, "analysis-1".takeIf { status == CeTaskStatus.SUCCESS })

    @Test
    fun `a finished task is not waited for`() {
        every { sonarClient.getCeTask("task-1") } returns task(CeTaskStatus.SUCCESS)

        assertEquals(AnalysisOutcome.Processed("analysis-1"), await())
        assertEquals(emptyList(), sleeps)
    }

    @Test
    fun `an unfinished task is polled until it succeeds`() {
        every { sonarClient.getCeTask("task-1") } returnsMany
            listOf(task(CeTaskStatus.PENDING), task(CeTaskStatus.IN_PROGRESS), task(CeTaskStatus.SUCCESS))

        assertEquals(AnalysisOutcome.Processed("analysis-1"), await())
        assertEquals(listOf(Duration.ofSeconds(5), Duration.ofSeconds(5)), sleeps)
    }

    @Test
    fun `a failed task carries the server's error and the task link`() {
        every { sonarClient.getCeTask("task-1") } returns task(CeTaskStatus.FAILED, "Unrecoverable indexing failures")

        assertEquals(
            AnalysisOutcome.NotProcessed("FAILED", "Unrecoverable indexing failures", "https://sonar.example.com/task-1"),
            await(),
        )
    }

    @Test
    fun `a canceled task is not processed`() {
        every { sonarClient.getCeTask("task-1") } returns task(CeTaskStatus.CANCELED)

        assertEquals("CANCELED", assertIs<AnalysisOutcome.NotProcessed>(await()).reason)
    }

    @Test
    fun `a task that never ends times out without overrunning the timeout`() {
        every { sonarClient.getCeTask("task-1") } returns task(CeTaskStatus.PENDING)

        assertEquals("timed out after 12 s", assertIs<AnalysisOutcome.NotProcessed>(await()).reason)
        assertEquals(Duration.ofSeconds(12), sleeps.reduce(Duration::plus))
    }

    @Test
    fun `a temporary outage does not end the wait`() {
        every { sonarClient.getCeTask("task-1") } throws
            SonarUnavailableException(IOException("refused")) andThen task(CeTaskStatus.SUCCESS)

        assertEquals(AnalysisOutcome.Processed("analysis-1"), await())
    }

    @Test
    fun `an outage that outlasts the timeout says nothing about the analysis`() {
        every { sonarClient.getCeTask("task-1") } throws SonarUnavailableException(IOException("refused"))

        assertContains(assertFailsWith<SonarUnavailableException> { await() }.message.orEmpty(), "refused")
        assertEquals(Duration.ofSeconds(12), sleeps.reduce(Duration::plus))
    }

    @Test
    fun `a task still pending after an outage times out`() {
        every { sonarClient.getCeTask("task-1") } throws
            SonarUnavailableException(IOException("refused")) andThen task(CeTaskStatus.PENDING)

        assertEquals("timed out after 12 s", assertIs<AnalysisOutcome.NotProcessed>(await()).reason)
    }

    @Test
    fun `a rejected request leaves the outcome unknown after one poll`() {
        every { sonarClient.getCeTask("task-1") } throws SonarRequestRejectedException(403, IOException("forbidden"))

        assertContains(assertIs<AnalysisOutcome.Unknown>(await()).explanation, "403")
        verify(exactly = 1) { sonarClient.getCeTask(any()) }
    }

    @Test
    fun `an unreadable answer leaves the outcome unknown after one poll`() {
        every { sonarClient.getCeTask("task-1") } throws SonarUnreadableAnswerException(IOException("not JSON"))

        assertContains(assertIs<AnalysisOutcome.Unknown>(await()).explanation, "not JSON")
        verify(exactly = 1) { sonarClient.getCeTask(any()) }
    }
}
