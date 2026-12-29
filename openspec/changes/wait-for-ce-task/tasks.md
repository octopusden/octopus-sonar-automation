Every group is test-first: the test items come before the implementation items.

## 1. SonarQube client

- [x] 1.1 Write failing tests for `ClassicSonarClient` against a local HTTP server:
  - [x] 1.1.1 `getCeTask` reads each of the five statuses, with and without `errorMessage`
  - [x] 1.1.2 `getComponent` sends `branch` or `pullRequest`, and accepts a missing `analysisDate`
  - [x] 1.1.3 a refused connection and a 5xx answer raise `SonarUnavailableException`
  - [x] 1.1.4 a 401, 403 or 404 answer raises `SonarRequestRejectedException` with its status
- [x] 1.2 Implement the DTOs, the two methods and the error translation (Decision 5)
  - [x] 1.2.1 (added on review) An answer that stalls halfway raises `SonarUnavailableException`
  - [x] 1.2.2 (added on review) An answer that is not the expected JSON raises `SonarUnreadableAnswerException`
  - [x] 1.2.3 (added on review) A 4xx answer with a `Retry-After` header, such as 429, raises `SonarRequestRejectedException`
- [x] 1.3 Confirm tests pass

## 2. Finding the task file

- [x] 2.1 Write failing tests for `ReportTaskFileLocator`:
  - [x] 2.1.1 each default location is found under the work directory
  - [x] 2.1.2 the newest file wins, and a file for another project is ignored
  - [x] 2.1.3 an explicit path replaces the search, including when that file is missing
  - [x] 2.1.4 no file, or a file without `ceTaskId`, gives no task
- [x] 2.2 Implement `ReportTaskFileLocator` and `ReportTask` (Decision 2)
  - [x] 2.2.1 (added on review) A file that cannot be read or parsed is logged and skipped
- [x] 2.3 Confirm tests pass

## 3. Waiting for the task

- [x] 3.1 Write failing tests for `CeTaskWaiter`, with a fake clock and no real sleeping:
  - [x] 3.1.1 success at the first poll sleeps zero times
  - [x] 3.1.2 pending, then in progress, then success gives `Processed`
  - [x] 3.1.3 `FAILED` and `CANCELED` give `NotProcessed` with the error message and link
  - [x] 3.1.4 a task that never ends gives `NotProcessed` naming the timeout
  - [x] 3.1.5 unavailability followed by success gives `Processed`
  - [x] 3.1.6 a rejected request gives `Unknown` without another poll
- [x] 3.2 Implement `AnalysisOutcome` and `CeTaskWaiter` (Decisions 4 and 5)
  - [x] 3.2.1 (added on review) An outage that outlasts the timeout is raised as `SonarUnavailableException`, not `NotProcessed`
  - [x] 3.2.2 (added on review) An unreadable task answer gives `Unknown` without another poll
- [x] 3.3 Confirm tests pass

## 4. Marking old data in the report

- [x] 4.1 Write failing tests for `ReportHtmlRenderer`:
  - [x] 4.1.1 both templates show the banner, reason, date and previous gate label
  - [x] 4.1.2 the no-issues template drops the "clean" claim when the data is old
  - [x] 4.1.3 the reason is HTML-escaped
  - [x] 4.1.4 without `staleAnalysis`, neither template shows a banner and the gate label is unchanged
- [x] 4.2 Implement `staleAnalysis` in `ReportData`, the mapper, the renderer and both templates (Decision 8)
- [x] 4.3 Confirm tests pass

## 5. Report workflow and command

- [x] 5.1 Write failing tests for `SonarReportWorkflow`:
  - [x] 5.1.1 `Processed` gives the same messages and report as the current command
  - [x] 5.1.2 `NotProcessed` sets the warning, never requests the gate check and emits no build problem
  - [x] 5.1.3 `NotProcessed` without an earlier analysis writes no report and succeeds
  - [x] 5.1.4 `NotProcessed` on a feature branch writes no report
  - [x] 5.1.5 `Unknown` logs its cause and runs the current flow
  - [x] 5.1.6 unavailability before the gate result sets a warning; after it, only logs
  - [x] 5.1.7 a 401 on the gate request fails the run
- [x] 5.2 Implement `SonarReportWorkflow` (Decisions 6 and 7)
  - [x] 5.2.1 (added on review) Delete this version's report from an earlier run before starting (Decision 10)
  - [x] 5.2.2 (added on review) Read the gate by analysis ID, and note newer branch data in the report (Decision 11)
- [x] 5.3 Write failing tests that `ReportGeneratorCommand` parses the new options, their defaults and blank paths
- [x] 5.4 Add `--work-dir`, `--report-task-file`, `--ce-task-timeout-seconds` and `--ce-task-poll-interval-seconds`, and call the workflow
  - [x] 5.4.1 (added on review) An outage after a gate check that printed nothing still sets the warning
  - [x] 5.4.2 (added on review) An outage right after a failed gate still emits the build problem (Decision 9)
  - [x] 5.4.3 (added on review) An outage during the whole wait sets the "unavailable" warning and sends no further request
- [x] 5.5 Confirm tests pass

## 6. `calculate-sonar-params`

- [x] 6.1 Write failing tests:
  - [x] 6.1.1 an empty value prints no `setParameter`, and a non-empty value prints the escaped message
  - [x] 6.1.2 the three default files are deleted and their sibling files are kept
  - [x] 6.1.3 a failed deletion logs a warning and does not throw
- [x] 6.2 Skip empty values, and add `--work-dir` with the cleanup (Decision 3)
- [x] 6.3 Confirm tests pass

## 7. Meta-runners

- [x] 7.1 Write failing tests over the XML: both meta-runners pass `--work-dir "%WORK_DIR%"`, and `GenerateSonarReport` declares `WORK_DIR` (default `%WORK_DIR%`) and `REPORT_TASK_FILE` (default blank)
- [x] 7.2 Check that every build configuration using `GenerateSonarReport` defines `WORK_DIR`. All of them do, and a build log confirmed that a step picks up meta-runner defaults it does not set itself
- [x] 7.3 Change both XML files and confirm tests pass

## 8. Documentation

- [x] 8.1 `docs/generate-sonar-report.md`: describe the wait, its outcomes and the new options, and correct the `NONE` note
- [x] 8.2 `docs/calculate-sonar-parameters.md`: describe the cleanup and `--work-dir`
- [x] 8.3 `docs/sonar-parameters-usage.md`: state that an empty `SONAR_TASK` is not set, so the build configuration's own value applies

## 9. Finalization

- [x] 9.1 `./gradlew build` is green, including detekt and ktlint
  - [x] 9.1.1 (added on review) New files have `InvalidPackageDeclaration` entries in `detekt-baseline.xml`, as every existing file does
- [x] 9.2 The step's SonarQube account can read `api/ce/task`. If it cannot, every build falls back to `Unknown` and this change has no effect
  - [x] 9.2.1 Checked from a build with the step's account: it read one task on the Community server and one on the Developer server
- [ ] 9.3 A pilot build on the plugin route waits for its task and shows its own analysis
- [x] 9.4 No fail mode and no template change slipped in (see "Out of scope" in the proposal)
- [x] 9.5 The accepted risks in `design.md` still match the implementation
