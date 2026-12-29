package org.octopusden.octopus.sonar.resolver.report

import org.octopusden.octopus.sonar.client.SonarClient
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.dto.StaleAnalysis
import org.slf4j.LoggerFactory
import java.io.File

data class SonarReportRequest(
    val projectKey: String,
    val projectName: String,
    val sourceBranch: String,
    val targetBranch: String,
    val componentName: String,
    val componentVersion: String,
    val serverUrl: String,
    val outputDir: File = File(ReportGenerator.DEFAULT_OUTPUT_DIR),
) {
    val isProductionBranch: Boolean get() = sourceBranch == targetBranch
}

/**
 * Reports one build's SonarQube results to TeamCity and writes the SAST report.
 *
 * The quality gate drives the build status unless the server is known not to have processed this
 * build's analysis. An unavailable SonarQube never fails the run; a rejected request does, so that
 * wrong credentials stay visible.
 */
class SonarReportWorkflow(
    private val request: SonarReportRequest,
    private val sonarClient: SonarClient,
    private val taskFileLocator: ReportTaskFileLocator,
    private val taskWaiter: CeTaskWaiter,
    private val qualityGateChecker: QualityGateChecker,
    private val echo: (String) -> Unit,
) {
    private val notifier =
        TeamCityNotifier(request.serverUrl, request.projectKey, request.sourceBranch, request.targetBranch)
    private val reportGenerator = ReportGenerator(sonarClient)

    fun run() {
        deleteLeftoverReport()

        val outcome: AnalysisOutcome
        val statusMessages: List<String>
        try {
            outcome = awaitAnalysis()
            statusMessages = statusMessages(outcome)
        } catch (e: SonarUnavailableException) {
            logger.warn("No report was generated: {}", e.message)
            echo(notifier.unavailableMessage())
            return
        }
        statusMessages.forEach(echo)

        if (!request.isProductionBranch) {
            echo("Skipping report generation for non production branch ${request.sourceBranch}")
            return
        }
        try {
            writeReport(outcome)
        } catch (e: SonarUnavailableException) {
            logger.warn("No report was generated: {}", e.message)
            if (statusMessages.isEmpty()) echo(notifier.unavailableMessage())
        }
    }

    /** A kept checkout can hold this version's report from an earlier run, which would be published if this run writes none. */
    private fun deleteLeftoverReport() {
        val report = ReportGenerator.outputFile(request.outputDir, request.componentName, request.componentVersion)
        if (report.exists() && !report.delete()) logger.warn("Could not delete {} left by an earlier run", report)
    }

    private fun awaitAnalysis(): AnalysisOutcome {
        val task = taskFileLocator.locate(request.projectKey)
        val outcome =
            if (task == null) {
                AnalysisOutcome.Unknown("no report-task.txt of ${request.projectKey} in ${taskFileLocator.locations.joinToString()}")
            } else {
                logger.info("Waiting for SonarQube to process task {}", task.ceTaskId)
                taskWaiter.await(task)
            }
        when (outcome) {
            is AnalysisOutcome.Processed ->
                if (outcome.analysisId == null) {
                    logger.warn("SonarQube did not name the analysis, so the results are the latest of the branch")
                }
            is AnalysisOutcome.Unknown ->
                logger.warn("Results may belong to an earlier analysis: {}", outcome.explanation)
            is AnalysisOutcome.NotProcessed ->
                logger.warn(
                    "SonarQube did not process the analysis ({}). Error: {}. Task: {}",
                    outcome.reason,
                    outcome.errorMessage ?: "none given",
                    outcome.taskUrl ?: "no link given",
                )
        }
        return outcome
    }

    private fun statusMessages(outcome: AnalysisOutcome): List<String> =
        when (outcome) {
            is AnalysisOutcome.NotProcessed -> listOf(notifier.notProcessedMessage(outcome.reason))
            is AnalysisOutcome.Processed, is AnalysisOutcome.Unknown ->
                notifier.buildMessages(
                    qualityGateChecker.check(request.projectKey, request.sourceBranch, outcome.analysisId()),
                )
        }

    private fun writeReport(outcome: AnalysisOutcome) {
        val staleAnalysis =
            if (outcome is AnalysisOutcome.NotProcessed) {
                val analysisDate = previousAnalysisDate()
                if (analysisDate == null) {
                    echo("Skipping report generation: no earlier analysis of ${request.sourceBranch} could be read")
                    return
                }
                StaleAnalysis(outcome.reason, analysisDate)
            } else {
                null
            }
        val outputFile =
            reportGenerator.generate(
                projectKey = request.projectKey,
                branch = request.sourceBranch,
                componentName = request.componentName,
                componentVersion = request.componentVersion,
                sonarProjectName = request.projectName,
                sonarServerUrl = request.serverUrl,
                outputDir = request.outputDir,
                staleAnalysis = staleAnalysis,
                analysisId = outcome.analysisId(),
            )
        echo("SAST report generated: ${outputFile.absolutePath}")
    }

    private fun AnalysisOutcome.analysisId() = (this as? AnalysisOutcome.Processed)?.analysisId

    private fun previousAnalysisDate(): String? =
        try {
            sonarClient.getComponent(request.sourceBranch, request.projectKey).analysisDate
        } catch (e: SonarRequestRejectedException) {
            logger.warn("Could not read the previous analysis: {}", e.message)
            null
        }

    companion object {
        private val logger = LoggerFactory.getLogger(SonarReportWorkflow::class.java)
    }
}
