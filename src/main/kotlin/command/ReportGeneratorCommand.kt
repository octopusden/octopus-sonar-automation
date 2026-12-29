package org.octopusden.octopus.sonar.command

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.parameters.options.check
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.int
import org.octopusden.octopus.sonar.client.impl.ClassicSonarClient
import org.octopusden.octopus.sonar.client.impl.SonarClientParametersProvider
import org.octopusden.octopus.sonar.resolver.report.CeTaskWaiter
import org.octopusden.octopus.sonar.resolver.report.QualityGateChecker
import org.octopusden.octopus.sonar.resolver.report.ReportTaskFileLocator
import org.octopusden.octopus.sonar.resolver.report.SonarReportRequest
import org.octopusden.octopus.sonar.resolver.report.SonarReportWorkflow
import java.nio.file.Path
import java.time.Duration

class ReportGeneratorCommand(
    private val environment: (String) -> String? = System::getenv,
) : CliktCommand(
        name = "generate-sonar-report",
    ) {
    private val sonarUrl by option(SONAR_SERVER_URL_OPTION, help = "Sonar server URL")
        .required()
        .check("$SONAR_SERVER_URL_OPTION is empty") { it.isNotEmpty() }

    private val componentName by option(COMPONENT_NAME_OPTION, help = "Component name")
        .required()
        .check("$COMPONENT_NAME_OPTION is empty") { it.isNotEmpty() }
    private val componentVersion by option(COMPONENT_VERSION_OPTION, help = "Component version")
        .required()
        .check("$COMPONENT_VERSION_OPTION is empty") { it.isNotEmpty() }

    private val sonarProjectKey by option(SONAR_PROJECT_KEY_OPTION, help = "Sonar project key")
        .required()
        .check("$SONAR_PROJECT_KEY_OPTION is empty") { it.isNotEmpty() }
    private val sonarProjectName by option(SONAR_PROJECT_NAME_OPTION, help = "Sonar project name (format: PROJECT/repo:component)")
        .required()
        .check("$SONAR_PROJECT_NAME_OPTION is empty") { it.isNotEmpty() }
    private val sonarSourceBranch by option(SONAR_SOURCE_BRANCH_OPTION, help = "Sonar source branch")
        .required()
        .check("$SONAR_SOURCE_BRANCH_OPTION is empty") { it.isNotEmpty() }
    private val sonarTargetBranch by option(SONAR_TARGET_BRANCH_OPTION, help = "Sonar target branch")
        .required()
        .check("$SONAR_TARGET_BRANCH_OPTION is empty") { it.isNotEmpty() }

    private val qualityGateMaxRetries by option(
        QUALITY_GATE_MAX_RETRIES_OPTION,
        help = "Max retries when quality gate status is NONE (not yet computed)",
    ).int()
        .default(20)
        .check("$QUALITY_GATE_MAX_RETRIES_OPTION must be >= 0") { it >= 0 }

    private val qualityGateRetryDelaySeconds by option(
        QUALITY_GATE_RETRY_DELAY_SECONDS_OPTION,
        help = "Seconds to wait between quality gate status retries",
    ).int()
        .default(5)
        .check("$QUALITY_GATE_RETRY_DELAY_SECONDS_OPTION must be >= 0") { it >= 0 }

    private val workDir by option(
        WORK_DIR_OPTION,
        help = "Directory the scanner ran in, searched for report-task.txt. Blank means the current directory",
    ).default("")

    private val reportTaskFile by option(
        REPORT_TASK_FILE_OPTION,
        help = "Path to report-task.txt, used instead of searching the work directory. Blank means search",
    ).default("")

    private val ceTaskTimeoutSeconds by option(
        CE_TASK_TIMEOUT_SECONDS_OPTION,
        help = "Seconds to wait for SonarQube to process the analysis",
    ).int()
        .default(300)
        .check("$CE_TASK_TIMEOUT_SECONDS_OPTION must be >= 0") { it >= 0 }

    private val ceTaskPollIntervalSeconds by option(
        CE_TASK_POLL_INTERVAL_SECONDS_OPTION,
        help = "Seconds between checks of the analysis task",
    ).int()
        .default(5)
        .check("$CE_TASK_POLL_INTERVAL_SECONDS_OPTION must be >= 1") { it >= 1 }

    override fun run() {
        val sonarClient = createSonarClient()
        SonarReportWorkflow(
            request =
                SonarReportRequest(
                    projectKey = sonarProjectKey,
                    projectName = sonarProjectName,
                    sourceBranch = sonarSourceBranch,
                    targetBranch = sonarTargetBranch,
                    componentName = componentName,
                    componentVersion = componentVersion,
                    serverUrl = sonarUrl,
                ),
            sonarClient = sonarClient,
            taskFileLocator =
                ReportTaskFileLocator(
                    workDir = Path.of(workDir),
                    explicitFile = reportTaskFile.takeIf { it.isNotBlank() }?.let(Path::of),
                ),
            taskWaiter =
                CeTaskWaiter(
                    sonarClient = sonarClient,
                    timeout = Duration.ofSeconds(ceTaskTimeoutSeconds.toLong()),
                    pollInterval = Duration.ofSeconds(ceTaskPollIntervalSeconds.toLong()),
                ),
            qualityGateChecker =
                QualityGateChecker(
                    sonarClient = sonarClient,
                    maxRetries = qualityGateMaxRetries,
                    retryDelaySeconds = qualityGateRetryDelaySeconds,
                ),
            echo = { echo(it) },
        ).run()
    }

    private fun createSonarClient() =
        ClassicSonarClient(
            object : SonarClientParametersProvider {
                override fun getBaseUrl() = sonarUrl

                override fun getUsername() = requiredVariable(SONAR_USERNAME_ENV)

                override fun getPassword() = requiredVariable(SONAR_PASSWORD_ENV)

                override fun getConnectTimeoutInMillis() = 30_000L

                override fun getReadTimeoutInMillis() = 60_000L
            },
        )

    private fun requiredVariable(name: String) =
        environment(name)?.takeIf { it.isNotEmpty() }
            ?: error("Environment variable $name must be set and non-empty")

    companion object {
        const val SONAR_SERVER_URL_OPTION = "--sonar-server-url"

        const val COMPONENT_NAME_OPTION = "--component-name"
        const val COMPONENT_VERSION_OPTION = "--component-version"

        const val SONAR_PROJECT_KEY_OPTION = "--sonar-project-key"
        const val SONAR_PROJECT_NAME_OPTION = "--sonar-project-name"
        const val SONAR_SOURCE_BRANCH_OPTION = "--sonar-source-branch"
        const val SONAR_TARGET_BRANCH_OPTION = "--sonar-target-branch"

        const val QUALITY_GATE_MAX_RETRIES_OPTION = "--quality-gate-max-retries"
        const val QUALITY_GATE_RETRY_DELAY_SECONDS_OPTION = "--quality-gate-retry-delay-seconds"

        const val WORK_DIR_OPTION = "--work-dir"
        const val REPORT_TASK_FILE_OPTION = "--report-task-file"
        const val CE_TASK_TIMEOUT_SECONDS_OPTION = "--ce-task-timeout-seconds"
        const val CE_TASK_POLL_INTERVAL_SECONDS_OPTION = "--ce-task-poll-interval-seconds"

        const val SONAR_USERNAME_ENV = "SONAR_USERNAME"
        const val SONAR_PASSWORD_ENV = "SONAR_PASSWORD"
    }
}
