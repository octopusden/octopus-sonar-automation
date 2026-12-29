## TL;DR

- `generate-sonar-report` can show results from an earlier analysis and leave the build green, even when SonarQube failed to process the current one.
- The command will wait for the SonarQube task that belongs to this build. If that task does not succeed, the build stays green with a warning, and the report says its data is old.
- Before rollout, expect some builds to turn red: a failed quality gate that was hidden by old data will now be seen.

## Why

SonarQube analysis has two halves. The scanner uploads a report from the agent, then a Compute Engine (CE) task on the server processes it.

- When the Gradle or Maven plugin scans inside the build step, nothing waits for the CE task.
- `generate-sonar-report` reads branch-level data, which always describes the last analysis the server processed.
- `QualityGateChecker` retries only on `NONE`. A branch with any earlier analysis returns its old status at once.

Two failures follow:

- The CE task fails, and the build is green with an old report.
- The CE task is slower than the report step, and the report misses this build's issues.

## What Changes

### Waiting for this build's analysis

- The command reads `ceTaskId` from the `report-task.txt` that every scanner writes, then polls `api/ce/task` until the task ends or 300 seconds pass.
- It searches the default Maven, Gradle and scanner CLI locations under `WORK_DIR`. An optional `--report-task-file` replaces the search.

| Result of the wait | Quality gate and build status | Report (production branch only, as today) |
|---|---|---|
| Processed | As today | As today |
| Not processed: failed, canceled or timed out | Warning text; the gate is ignored | Previous analysis, with a banner and its date |
| Unknown: no task file, or SonarQube refuses the task request or answers it unreadably | As today, plus a logged warning | As today |

- When SonarQube is unavailable, the step sets a warning, writes no report and succeeds.
- When a task was not processed and the branch has no earlier analysis, the step also writes no report and succeeds.

### Other builds of the same branch

- The quality gate is read for this build's own analysis, so a newer analysis of the same branch cannot pass or fail this build.
- Issues and hotspots can only be read per branch. If a newer analysis has arrived, the report says that they may come from it.

### Leftover files

- `calculate-sonar-params` deletes `report-task.txt` from the default locations before the scan. Otherwise an agent that keeps its checkout could offer the previous build's successful task as this build's.
- `generate-sonar-report` deletes this version's report from an earlier run before it starts, so a skipped report leaves none behind.

### Empty parameters

- `calculate-sonar-params` stops printing `setParameter` messages with an empty value. TeamCity already rejects them and keeps the parameter unchanged, so only the log warning disappears.

## Affected areas

- `sonar-client`: two new API calls and typed errors.
- `src/main/kotlin`: `ReportGeneratorCommand`, `CalculateSonarParametersCommand`, `resolver/report`.
- `src/main/resources/templates`: both report templates.
- `metarunners/GenerateSonarReport.xml` and `metarunners/CalculateSonarParameters.xml`.
- `docs/generate-sonar-report.md`, `docs/calculate-sonar-parameters.md` and `docs/sonar-parameters-usage.md`.

**Behaviour changes for existing builds:**

- A failed quality gate already emits a `buildProblem`. Builds that were green on old data can now fail on their own gate.
- The report step can take up to about five minutes longer when the server is slow.
- `GenerateSonarReport` gains a `WORK_DIR` parameter that defaults to `%WORK_DIR%`. A build configuration that does not define `WORK_DIR` will not start.

## Out of scope

- Failing the build when the CE task fails (`--on-ce-failure=warn|fail`). Only one consumer needs it, so it is a follow-up.
- Setting `sonar.qualitygate.wait=true` in build templates. The scanner would then fail the build itself, bypassing this command.
- Changing what a failed quality gate does. It still fails the build when it belongs to this build.
