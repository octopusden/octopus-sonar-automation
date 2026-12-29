package org.octopusden.octopus.sonar.client

import org.octopusden.octopus.sonar.client.dto.CeTaskDTO
import org.octopusden.octopus.sonar.client.dto.ComponentDTO
import org.octopusden.octopus.sonar.client.dto.HotspotsResponseDTO
import org.octopusden.octopus.sonar.client.dto.IssuesResponseDTO
import org.octopusden.octopus.sonar.client.dto.MeasuresResponseDTO
import org.octopusden.octopus.sonar.client.dto.QualityGateResponseDTO

/**
 * Clean interface for interacting with the SonarQube API.
 *
 * A `branch` parameter can be either a branch name (e.g. `"master"`) or a
 * pull-request reference (e.g. `"pull-requests/123"`).
 * The implementation transparently translates this into the correct
 * `&branch=` or `&pullRequest=` query parameter.
 *
 * Every method throws [SonarUnavailableException] or [SonarRequestRejectedException]
 * when SonarQube does not answer the request successfully, and
 * [SonarUnreadableAnswerException] when the answer is not the expected JSON.
 */
interface SonarClient {
    fun getMeasures(
        branch: String,
        component: String,
        metricKeys: String,
    ): MeasuresResponseDTO

    fun getQualityGateStatus(
        branch: String,
        projectKey: String,
    ): QualityGateResponseDTO

    /**
     * Searches for issues in SonarQube.
     *
     * @param inNewCodePeriod when `true`, restricts results to the new code period.
     *                        When `null`, the parameter is omitted from the request.
     */
    fun searchIssues(
        componentKeys: String,
        branch: String,
        resolved: Boolean,
        ps: Int,
        p: Int,
        inNewCodePeriod: Boolean? = null,
    ): IssuesResponseDTO

    fun searchHotspots(
        project: String,
        branch: String,
        status: String,
        ps: Int,
        p: Int,
    ): HotspotsResponseDTO

    fun getCeTask(id: String): CeTaskDTO

    /** The gate of one analysis, whatever has been processed for its branch since. */
    fun getAnalysisQualityGateStatus(analysisId: String): QualityGateResponseDTO

    /** Returns the ID of the most recent analysis of [branch], or `null` when it has none. */
    fun getLatestAnalysisId(
        branch: String,
        project: String,
    ): String?

    /** The component's `analysisDate` is the date of the last analysis processed for [branch]. */
    fun getComponent(
        branch: String,
        component: String,
    ): ComponentDTO
}
