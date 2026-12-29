# Generate Sonar Report

Checks the SonarQube quality gate, notifies TeamCity, and generates an HTML SAST report for a component.

---

## How It Works

The `generate-sonar-report` command performs four steps:

1. **Waiting for the Analysis**: waits until SonarQube has processed the analysis this build uploaded.
2. **Quality Gate Check** — queries SonarQube for quality gate status, new issue count, and metric ratings.
3. **TeamCity Notification** — translates the result into build-level feedback (build problems or status warnings).
4. **HTML Report Generation** _(production branches only)_ — fetches up to 10,000 issues and up to 10,000 hotspots (SonarQube's per-query API limit), then renders a self-contained HTML report. A warning banner is shown when either result set was capped.

The HTML report is only generated when `sourceBranch == targetBranch` (i.e. on production/release branches). For feature branches and PRs, only the quality gate check and TeamCity notification are performed.

---

## Waiting for the Analysis

A scanner uploads its report, and a Compute Engine (CE) task on the SonarQube server then processes it. Until that task succeeds, every branch query returns the previous analysis.

The command reads the task ID from the `report-task.txt` written by the scanner and polls `ce/task` until the task ends or `--ce-task-timeout-seconds` pass. It looks for the file under `--work-dir`:

| Scanner       | Location                       |
|---------------|--------------------------------|
| Maven plugin  | `target/sonar/report-task.txt` |
| Gradle plugin | `build/sonar/report-task.txt`  |
| Scanner CLI   | `.scannerwork/report-task.txt` |

Files that name another project are ignored, and the newest of the rest is used. Set `--report-task-file` when the scanner writes the file elsewhere. A relative path resolves against the current directory (the checkout directory in the meta-runner), not against `--work-dir`. That file is not cleaned up between builds, so make sure a leftover one cannot be picked up.

| Result                                                        | Build status                                                                           | Report (production branches)                                                         |
|---------------------------------------------------------------|----------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------|
| Task succeeded                                                | From the quality gate                                                                  | This build's analysis                                                                |
| Task failed, was canceled or timed out                        | `Warning: SonarQube did not process the analysis (<reason>)`; the gate is not checked | Previous analysis, marked with a banner and its date. None if there is no earlier one |
| No usable task file, or the task request was rejected or its answer unreadable | From the quality gate, with a warning in the log                                       | Latest processed analysis, which may be an earlier one                               |
| SonarQube is unavailable (no connection or a 5xx answer)      | `Warning: SonarQube is unavailable, no report was generated`                           | None                                                                                 |

The quality gate of a succeeded task is read for that exact analysis, so another build of the same branch cannot change it. SonarQube returns issues, hotspots and ratings only for the latest analysis of a branch. If a newer analysis has arrived, the report shows a notice that its issues and hotspots may come from it.

The step succeeds in the second and fourth case. An outage during the wait is retried until the timeout; if SonarQube is still unavailable then, the fourth case applies. If SonarQube becomes unavailable after a status was already set, that status stays.

The SonarQube account needs permission to read `ce/task` for the project. Without it, the command cannot wait and falls into the third case.

---

## Quality Gate Check

The `QualityGateChecker` queries SonarQube for:

| Check               | API                           | Description                              |
|---------------------|-------------------------------|------------------------------------------|
| Quality gate status | `qualitygates/project_status` | Overall pass/fail                        |
| New issue count     | `issues/search` (new code)    | Unresolved issues in the new code period |
| Failed metrics      | `measures/component`          | Rating metrics below target              |

The issue count and metrics are requested only when the gate passed. A failed gate is reported at once, so a SonarQube outage after it cannot hide the failure.

**Quality gate statuses:**

| Status  | Meaning                                                                          |
|---------|----------------------------------------------------------------------------------|
| `OK`    | Gate passed                                                                      |
| `WARN`  | Gate passed with warnings — treated as **passed** (same as `OK`)                 |
| `ERROR` | Gate failed                                                                      |
| `NONE`  | Gate not yet computed — checker retries up to `--quality-gate-max-retries` times |

> **Pending gate (`NONE`):** SonarQube returns `NONE` for a branch that has never been analysed. A branch with an earlier analysis returns that analysis's status at once, so `NONE` does not show whether the current analysis is still being processed; see [Waiting for the Analysis](#waiting-for-the-analysis). The checker retries `NONE`, waiting `--quality-gate-retry-delay-seconds` seconds between attempts. If the status is still `NONE` after all retries, the build fails.

**Metrics checked:**

| Metric Key                                | Display Name        |
|-------------------------------------------|---------------------|
| `software_quality_reliability_rating`     | reliability         |
| `software_quality_security_rating`        | security            |
| `software_quality_maintainability_rating` | maintainability     |
| `security_review_rating`                  | security hotspots   |

---

## TeamCity Notification

The `TeamCityNotifier` translates the quality gate result into TeamCity service messages:

| Condition                                            | Message Type   | Effect                            |
|------------------------------------------------------|----------------|-----------------------------------|
| Quality gate **FAILED**                              | `buildProblem` | Fails the build                   |
| New issues found (feature/PR branch)                 | `buildStatus`  | Warning with count                |
| New issues + failed metrics (production branch)      | `buildStatus`  | Warning with count + metric names |
| No new issues but failed metrics (production branch) | `buildStatus`  | Warning with metric names         |
| All clean                                            | _(none)_       | Clean build                       |

All messages include a direct link to the SonarQube dashboard or issues page.

---

## HTML Report Pipeline

### 1. Data Fetching (`ReportDataFetcher`)

Fetches from SonarQube with automatic pagination (page size: 500):

| Data            | API Endpoint                  | Filter                    |
|-----------------|-------------------------------|---------------------------|
| Issues          | `issues/search`               | Unresolved only           |
| Hotspots        | `hotspots/search`             | `TO_REVIEW` status only   |
| Quality gate    | `qualitygates/project_status` | —                         |
| Total effort    | `issues/search` (p=1)         | Effort total from header  |

### 2. Data Mapping (`ReportDataMapper`)

Maps raw SonarQube DTOs into report-friendly structures:

- **Issues**: severity (from impacts if available), message, rule, type, file name, line number, and effort.
- **Hotspots**: message, rule, vulnerability probability, security category, file name, and line number.
- **Repository**: extracted from `SONAR_PROJECT_NAME` (the part before `:`).

### 3. HTML Rendering (`ReportHtmlRenderer`)

Renders the report using Apache Velocity templates:

| Template                  | Used When                        |
|---------------------------|----------------------------------|
| `sast-report.vm`          | Issues or hotspots exist         |
| `sast-no-issue-report.vm` | No issues and no hotspots found  |

The report includes:
- Component name, version, and repository
- Quality gate status with visual indicator
- Total effort estimate
- Summary counts by severity (blocker, high, medium, low, info)
- Detailed issue table with links to SonarQube
- Detailed hotspot table with links to SonarQube

### Output

The report is written to the working directory as:

```text
sonar-report/<component-name>-<component-version>-sast-report.html
```

Special characters in component name and version are replaced with `_`. The command deletes this file at the start of each run, so a run that writes no report does not leave an earlier one behind.

---

## Usage

Set the required environment variables for SonarQube authentication (`SONAR_USERNAME` & `SONAR_PASSWORD`), then run:

```bash
java -jar sonar-automation-<version>.jar generate-sonar-report \
  --sonar-server-url=<url> \
  --component-name=<name> \
  --component-version=<version> \
  --sonar-project-key=<key> \
  --sonar-project-name=<name> \
  --sonar-source-branch=<branch> \
  --sonar-target-branch=<branch>
```

| Option                               | Required | Description                                           |
|--------------------------------------|----------|-------------------------------------------------------|
| `--sonar-server-url`                 | Yes      | SonarQube server URL                                  |
| `--component-name`                   | Yes      | Component name                                        |
| `--component-version`                | Yes      | Component version                                     |
| `--sonar-project-key`                | Yes      | SonarQube project key (from `calculate-sonar-params`) |
| `--sonar-project-name`               | Yes      | SonarQube project name (`PROJECT/repo:component`)     |
| `--sonar-source-branch`              | Yes      | Source branch being analysed                          |
| `--sonar-target-branch`              | Yes      | Target/base branch for comparison                     |
| `--quality-gate-max-retries`         | No       | Retries when gate status is `NONE` (default: `20`)    |
| `--quality-gate-retry-delay-seconds` | No       | Seconds between retries (default: `5`)                |
| `--work-dir`                         | No       | Directory the scanner ran in (default: current directory) |
| `--report-task-file`                 | No       | Path to `report-task.txt`, instead of searching `--work-dir` |
| `--ce-task-timeout-seconds`          | No       | Seconds to wait for the analysis (default: `300`)     |
| `--ce-task-poll-interval-seconds`    | No       | Seconds between polls (default: `5`)                  |
| `env.SONAR_USERNAME`                 | Yes      | SonarQube username                                    |
| `env.SONAR_PASSWORD`                 | Yes      | SonarQube password                                    |

In practice this is invoked automatically by the `GenerateSonarReport` TeamCity metarunner, using parameters set by [`calculate-sonar-params`](calculate-sonar-parameters.md).

The metarunner passes its `WORK_DIR` and `REPORT_TASK_FILE` parameters to the matching options. `WORK_DIR` defaults to the build configuration's `%WORK_DIR%`, which must be defined, otherwise the build does not start.
