## Purpose

Defines which TeamCity `setParameter` messages `calculate-sonar-params` prints. It does not define how the values are calculated.

## ADDED Requirements

### Requirement: Empty parameters are not printed

`calculate-sonar-params` SHALL print a `setParameter` message for each calculated parameter that has a value, and SHALL print none for a parameter whose value is empty.

#### Scenario: Component without a build-tool plugin task
- **WHEN** `SONAR_TASK` is calculated as an empty string
- **THEN** the output has no `setParameter` message for `SONAR_TASK`

#### Scenario: Parameter with a value
- **WHEN** `SONAR_PROJECT_KEY` has a value
- **THEN** the output sets it, escaped as before
