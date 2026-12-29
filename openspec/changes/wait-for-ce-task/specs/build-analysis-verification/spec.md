## Purpose

Defines how `generate-sonar-report` establishes that SonarQube processed the current build's analysis, and what it reports when that did not happen. It does not define when a quality gate passes.

## ADDED Requirements

### Requirement: The report waits for the current build's analysis

When a report task file is found, the command SHALL poll the CE task it names until the task ends or the timeout passes, before it reads any quality gate, measure, issue or hotspot. The timeout SHALL default to 300 seconds and the poll interval to 5 seconds, and both SHALL be configurable.

#### Scenario: Task finishes after the report step starts
- **WHEN** the CE task is in progress at the first poll and succeeds at a later one
- **THEN** the gate result and the report come from this build's analysis

#### Scenario: Task already finished
- **WHEN** the CE task has succeeded at the first poll
- **THEN** the command continues without waiting, and its messages and report are the same as before this change

#### Scenario: SonarQube is briefly unavailable during the wait
- **WHEN** a poll fails with a connection error or a 5xx answer and a later poll within the timeout reports success
- **THEN** the command continues as for any successful task

### Requirement: Another build's analysis does not decide this build's gate

When the processed task names its analysis, the command SHALL read the quality gate of that analysis, for both the build status and the report. When a newer analysis of the branch exists once the report data has been read, the report SHALL say that its issues and hotspots may come from the newer analysis. A 4xx answer to that check SHALL be logged and SHALL NOT prevent the report.

#### Scenario: Newer analysis passes while this build's gate failed
- **WHEN** this build's analysis has a failed gate and a newer analysis of the branch has a passed one
- **THEN** the build problem is emitted, and the report shows the failed gate and the notice

#### Scenario: Newer analysis fails while this build's gate passed
- **WHEN** this build's analysis has a passed gate and a newer analysis of the branch has a failed one
- **THEN** no build problem is emitted

#### Scenario: No newer analysis
- **WHEN** this build's analysis is the latest of the branch
- **THEN** the report has no notice

### Requirement: The task file is found without configuration in standard layouts

The command SHALL look for `target/sonar/report-task.txt`, `build/sonar/report-task.txt` and `.scannerwork/report-task.txt` under the work directory. It SHALL ignore files that name another project and SHALL use the newest of the rest. A non-blank `--report-task-file` SHALL replace this search.

#### Scenario: Build runs in a subdirectory
- **WHEN** the work directory is `core` and the plugin wrote `core/build/sonar/report-task.txt`
- **THEN** that file is used

#### Scenario: Several task files
- **WHEN** two default locations hold files for the current project
- **THEN** the most recently modified one is used

#### Scenario: File of another project
- **WHEN** the only file found names a different project key
- **THEN** it is treated as if no file was found

#### Scenario: Blank explicit path
- **WHEN** `--report-task-file` is passed with an empty value
- **THEN** the default locations are searched

### Requirement: An unprocessed analysis does not fail the build

When the CE task is failed, canceled or reported as unfinished at the timeout, the command SHALL succeed, SHALL set the build status text to `Warning: SonarQube did not process the analysis (<reason>)`, and SHALL NOT emit a quality gate build problem. It SHALL log the task link and the server's error message when they are available.

#### Scenario: Task failed
- **WHEN** the CE task ends as `FAILED` with an error message
- **THEN** the build status warning names `FAILED`, and the log holds the error message and the task link

#### Scenario: Task canceled
- **WHEN** the CE task ends as `CANCELED`
- **THEN** the build status warning names `CANCELED`

#### Scenario: Task timed out
- **WHEN** the CE task is still pending when the timeout passes
- **THEN** the build status warning names the timeout and its length

#### Scenario: Previous gate was failed
- **WHEN** the CE task failed and the previous analysis has a failed quality gate
- **THEN** no build problem is emitted

### Requirement: A report built from an earlier analysis says so

When the analysis was not processed, a report generated for a production branch SHALL show a banner at the top with the reason and the date of the analysis the data comes from, and SHALL label the quality gate as the previous one.

#### Scenario: Earlier analysis has issues
- **WHEN** the CE task failed and the earlier analysis has issues
- **THEN** the report shows the banner with that analysis's date, and the gate is labelled as previous

#### Scenario: Earlier analysis has no issues
- **WHEN** the CE task failed and the earlier analysis has no issues or hotspots
- **THEN** the report shows the banner and does not state that the code in the branch is clean

#### Scenario: No earlier analysis
- **WHEN** the CE task failed and the branch has never been processed
- **THEN** no report is written and the command succeeds with the warning

#### Scenario: Feature branch or pull request
- **WHEN** the CE task failed and the source branch differs from the target branch
- **THEN** the warning is set and no report is written

### Requirement: An unidentifiable analysis keeps the existing behaviour

When no usable task file is found, or SonarQube rejects the task request with a 4xx answer or gives an answer to it that cannot be read, the command SHALL log a warning with the cause and SHALL then check the gate and generate the report as it did before this change.

#### Scenario: No task file
- **WHEN** no task file exists at any searched location
- **THEN** the log names the searched locations, and the gate check and report run as before

#### Scenario: Task request rejected
- **WHEN** SonarQube answers the task request with 403
- **THEN** the log holds the HTTP status, and the gate check still decides the build status

#### Scenario: Task answer cannot be read
- **WHEN** the task request is answered with something other than the expected JSON, or with an unknown task status
- **THEN** the log holds the cause, the task is not polled again, and the gate check still decides the build status

#### Scenario: Gate answer cannot be read
- **WHEN** the quality gate request is answered with something other than the expected JSON
- **THEN** the command fails

### Requirement: An unavailable SonarQube does not fail the build

When SonarQube cannot be reached or answers with 5xx while data is being read, the command SHALL log a warning, SHALL write no report and SHALL succeed. It SHALL set a warning build status text unless it has already set a build status or a build problem in this run.

#### Scenario: Server down for the whole step
- **WHEN** every request to SonarQube fails to connect
- **THEN** the build status holds a warning, no report is written and the command succeeds

#### Scenario: Server still down when the wait ends
- **WHEN** a task file was found and the last poll before the timeout fails with a connection error or a 5xx answer
- **THEN** the build status warning says SonarQube is unavailable, no further request is sent, no report is written and the command succeeds

#### Scenario: Server goes down after the gate check
- **WHEN** the gate check has set a build status or a build problem, and the report requests then fail to connect
- **THEN** that status stays in place, no report is written and the command succeeds

#### Scenario: Server goes down right after a failed gate is read
- **WHEN** the gate request answers `ERROR` and every later request fails to connect
- **THEN** the quality gate build problem is emitted, no report is written and the command succeeds

#### Scenario: Wrong credentials
- **WHEN** SonarQube rejects the gate request with 401
- **THEN** the command fails

### Requirement: A report from an earlier run is not left behind

The command SHALL delete the report file of the same component and version before it does anything else, so that a run without a report leaves none. It SHALL keep the reports of other versions, and a failed deletion SHALL be logged without failing the command.

#### Scenario: Skipped report on a kept checkout
- **WHEN** an earlier run left a report for this version and SonarQube is unavailable in this run
- **THEN** no report for this version remains

### Requirement: A task file from an earlier build is not used

`calculate-sonar-params` SHALL delete any report task file at the default locations under the work directory. It SHALL NOT delete anything else, and a failed deletion SHALL NOT fail the command.

#### Scenario: Checkout kept from the previous build
- **WHEN** the agent kept a `report-task.txt` from the previous build and no scanner runs in this one
- **THEN** `generate-sonar-report` finds no task file

#### Scenario: File cannot be deleted
- **WHEN** deleting a leftover file fails
- **THEN** a warning is logged and the parameters are still set
