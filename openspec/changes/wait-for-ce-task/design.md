## Context

- `ReportGeneratorCommand.run` checks the quality gate, prints TeamCity messages, then generates the report. It builds its collaborators inline, so its flow has no tests.
- `QualityGateChecker` and `ReportDataFetcher` each read the gate by branch. Neither can tell which build the data came from.
- `ClassicSonarClient` lets Feign exceptions escape. `sonar-client` declares Feign as `implementation`, so the application module cannot catch them by type.
- `CalculateSonarParameters` and `SonarRunner` already accept `WORK_DIR`. `GenerateSonarReport` does not.

## Goals / Non-Goals

**Goals:**

- Never present an earlier analysis as this build's when the CE task is known to have failed.
- Keep a SonarQube outage from failing a build.
- Leave output unchanged when the analysis was processed.

**Non-Goals:**

- Detecting a plugin that should have run and did not. A missing `report-task.txt` keeps today's behaviour.
- Retrying a failed analysis.

## Structure

### Client (`sonar-client`)

```kotlin
interface SonarClient {
    fun getCeTask(id: String): CeTaskDTO                               // GET /api/ce/task
    fun getComponent(branch: String, component: String): ComponentDTO  // GET /api/components/show
}

enum class CeTaskStatus { PENDING, IN_PROGRESS, SUCCESS, FAILED, CANCELED }
data class CeTaskDTO(val id: String, val status: CeTaskStatus, val errorMessage: String?, val analysisId: String?)
data class ComponentDTO(val key: String, val analysisDate: String?)

sealed class SonarClientException(message: String, cause: Throwable) : RuntimeException(message, cause)
class SonarUnavailableException(...) : SonarClientException(...)
class SonarRequestRejectedException(val status: Int, ...) : SonarClientException(...)
class SonarUnreadableAnswerException(...) : SonarClientException(...)
```

Existing `SonarClient` methods stay as they are. The DTOs above omit the response wrappers (`task`, `component`).

### Analysis outcome (`resolver/report`)

```kotlin
data class ReportTask(val ceTaskId: String, val ceTaskUrl: String?, val projectKey: String?)

sealed interface AnalysisOutcome {
    data class Processed(val analysisId: String?) : AnalysisOutcome
    data class NotProcessed(val reason: String, val errorMessage: String?, val taskUrl: String?) : AnalysisOutcome
    data class Unknown(val explanation: String) : AnalysisOutcome
}

/** Finds and parses the report-task.txt of the current project. */
class ReportTaskFileLocator(workDir: Path, explicitFile: Path? = null) {
    val locations: List<Path>
    fun locate(projectKey: String): ReportTask?
}

/** Deletes report-task.txt files of earlier builds. */
class ReportTaskFileCleaner(workDir: Path) {
    fun clean()
}

/** Polls one CE task until it ends or the timeout passes. */
class CeTaskWaiter(sonarClient: SonarClient, timeout: Duration, pollInterval: Duration, clock: Clock, sleep: (Duration) -> Unit) {
    fun await(task: ReportTask): AnalysisOutcome
}

/** Runs locate, wait, gate check, notification and report for one build. */
class SonarReportWorkflow(...) {
    fun run()
}
```

`ReportGeneratorCommand` parses options, builds these classes and calls `run()`.

## Decisions

### 1. Identify the analysis by `ceTaskId`

- `report-task.txt` is written by all three scanners and names the exact task.
- `api/ce/component` and `api/ce/activity` need admin rights, so looking the task up by project is not possible with the step's account.

### 2. Search under `WORK_DIR`, without changing the step's directory

- Both commands gain `--work-dir`. Blank means the current directory; a relative path resolves against it.
- Locations, relative to that directory: `target/sonar/report-task.txt`, `build/sonar/report-task.txt`, `.scannerwork/report-task.txt`.
- The report step itself stays at the checkout root, because the jar path and the `sonar-report/` output are relative to it.
- When several files exist, files for a different `projectKey` are discarded and the newest remaining one is used.
- An explicit `--report-task-file` is the only file considered. A relative path resolves against the current directory, and a file for a different project is still discarded. A blank value counts as absent, because the meta-runner always passes the option.

### 3. Delete leftover task files before the scan

- `calculate-sonar-params` runs before every scan, so any file at a default location at that point belongs to an earlier build.
- It deletes only the three exact files under `--work-dir`. It never deletes directories or searches recursively.
- A failed deletion is logged and does not fail the step.

### 4. A refused task request is `Unknown`, not `NotProcessed`

- A 4xx answer to `api/ce/task` says nothing about the analysis.
- Treating it as `NotProcessed` would switch the quality gate off for every build if the account lacked permission.
- `Unknown` keeps today's behaviour and logs the HTTP status.
- An answer that is not the expected JSON, such as a proxy's page or a task status this version does not know, is `Unknown` for the same reason. It is not polled again.

### 5. Keep polling through temporary unavailability

- Connection errors, timeouts and 5xx answers raise `SonarUnavailableException`. The waiter retries them until its own timeout.
- If the last poll still fails, the waiter throws that exception. The state of the task is not known, so `NotProcessed` would be a claim about the analysis that nobody checked.
- Defaults: `--ce-task-timeout-seconds` 300, `--ce-task-poll-interval-seconds` 5. The first poll is immediate, so a finished task costs one request.

### 6. `NotProcessed` never evaluates the quality gate

- The workflow skips `QualityGateChecker` and sets the status text `Warning: SonarQube did not process the analysis (<reason>)`.
- `<reason>` is `FAILED`, `CANCELED` or `timed out after <n> s`. The server's `errorMessage` and the task link go to the log.
- `getComponent` runs before any other report request. If it returns no `analysisDate`, is rejected, or the server is unavailable, the report is skipped.

### 7. One place handles unavailability

- `SonarReportWorkflow` catches `SonarUnavailableException` from the wait, the gate check and the report, and finishes successfully without a report.
- An outage that outlasts the wait ends the run without any further request.
- Rejected requests outside the CE poll and the `getComponent` call still fail the step, as today. So do unreadable answers outside the CE poll. A wrong password must stay visible.
- The workflow prints at most one `buildStatus` for the CE result or unavailability. If gate messages were already printed, it only logs the later failure. A passed gate prints nothing, so an outage after it still sets the warning.

### 8. Old data is marked in both templates

- `ReportData` gains a nullable `staleAnalysis` holding the reason and date. Null renders exactly today's HTML.
- When it is set, both templates show the banner, and the gate label becomes `Previous quality gate: passed` or `Previous quality gate: failed`.
- `sast-no-issue-report.vm` also replaces "All code in this branch is clean", which would be a claim about code SonarQube has not processed.

### 9. A failed gate is reported without further requests

- `QualityGateChecker` returns a failed gate at once. It requests the new issue count and the ratings only for a passed gate.
- The build problem never used those values, so its text is unchanged.
- Otherwise an outage in one of those requests would replace a known gate failure with an "unavailable" warning and leave the build green.

### 10. Delete this version's earlier report first

- A run can succeed without a report. On a kept checkout, the report of an earlier run of the same version would then be published as this build's.
- `SonarReportWorkflow` deletes that one file before it waits. Reports of other versions stay, because they are not this command's output.
- A failed deletion is logged and does not fail the step.

### 11. The gate is read by analysis ID, and the report says when newer data arrived

- Another build can finish its analysis of the same branch after this build's task. A gate read by branch would then be the other build's.
- A successful task names its `analysisId`. `QualityGateChecker` and `ReportDataFetcher` read the gate with `project_status?analysisId=`.
- Issues, hotspots and ratings can only be read per branch. After reading them, `ReportDataFetcher` compares the latest entry of `api/project_analyses/search` with this build's analysis. If they differ, both templates show a notice.
- The report is still written in that case. Skipping it would leave busy branches without reports.
- If the latest analysis cannot be read because of a 4xx answer, the report has no notice and the cause is logged.
- Without an `analysisId` (`Unknown`, or a task that names none), the gate is read by branch and no comparison is made.

## Risks / Trade-offs

- The new issue count and the ratings in the build status text can come from a newer analysis. Accepted: they only affect a warning, never whether the build fails.

- A custom `--report-task-file` path is not cleaned before the scan. A leftover file there can still pass for this build's. Accepted because the option is for unusual layouts and the default paths are covered.
- A task can finish between the timeout and the report requests. The banner then describes current data as previous. Accepted: the warning is overcautious and nothing old is shown as current.
- Feign retries a failed connection itself, so the wait can overrun its timeout by one request with its retries. Accepted because the overrun is bounded.
- Adding `WORK_DIR` to `GenerateSonarReport` stops configurations that do not define it. Task 7.2 checks usages before release.
