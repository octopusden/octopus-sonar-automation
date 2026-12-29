package org.octopusden.octopus.sonar.resolver.report

import org.octopusden.octopus.sonar.client.SonarClient
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.client.dto.CeTaskStatus
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

/**
 * Polls one Compute Engine task until it ends or [timeout] passes.
 *
 * An unavailable server is polled again, since the task may still finish. A rejected request is
 * not: it says nothing about the analysis, so the outcome is [AnalysisOutcome.Unknown].
 */
class CeTaskWaiter(
    private val sonarClient: SonarClient,
    private val timeout: Duration,
    private val pollInterval: Duration,
    private val clock: Clock = Clock.systemUTC(),
    private val sleep: (Duration) -> Unit = { Thread.sleep(it.toMillis()) },
) {
    fun await(task: ReportTask): AnalysisOutcome {
        val deadline = clock.instant() + timeout
        var lastFailure: SonarUnavailableException? = null
        while (true) {
            try {
                poll(task)?.let { return it }
                lastFailure = null
            } catch (e: SonarUnavailableException) {
                logger.warn("Could not read SonarQube task {}: {}", task.ceTaskId, e.message)
                lastFailure = e
            }
            val remaining = Duration.between(clock.instant(), deadline)
            if (!remaining.isPositive) {
                return AnalysisOutcome.NotProcessed("timed out after ${timeout.toSeconds()} s", lastFailure?.message, task.ceTaskUrl)
            }
            sleep(minOf(pollInterval, remaining))
        }
    }

    private fun poll(task: ReportTask): AnalysisOutcome? =
        try {
            val ceTask = sonarClient.getCeTask(task.ceTaskId)
            when (ceTask.status) {
                CeTaskStatus.PENDING, CeTaskStatus.IN_PROGRESS -> null
                CeTaskStatus.SUCCESS -> AnalysisOutcome.Processed
                CeTaskStatus.FAILED, CeTaskStatus.CANCELED ->
                    AnalysisOutcome.NotProcessed(ceTask.status.name, ceTask.errorMessage, task.ceTaskUrl)
            }
        } catch (e: SonarRequestRejectedException) {
            AnalysisOutcome.Unknown("SonarQube answered the request for task ${task.ceTaskId} with HTTP ${e.status}")
        }

    companion object {
        private val logger = LoggerFactory.getLogger(CeTaskWaiter::class.java)
    }
}
