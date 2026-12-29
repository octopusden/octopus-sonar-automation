package org.octopusden.octopus.sonar.resolver.report

/** What is known about SonarQube's processing of the current build's analysis. */
sealed interface AnalysisOutcome {
    /** [analysisId] is `null` only when the server did not name the analysis. */
    data class Processed(
        val analysisId: String?,
    ) : AnalysisOutcome

    /** Branch data on the server, if any, comes from an earlier analysis. */
    data class NotProcessed(
        val reason: String,
        val errorMessage: String?,
        val taskUrl: String?,
    ) : AnalysisOutcome

    /** The analysis could not be identified, so branch data may or may not belong to this build. */
    data class Unknown(
        val explanation: String,
    ) : AnalysisOutcome
}
