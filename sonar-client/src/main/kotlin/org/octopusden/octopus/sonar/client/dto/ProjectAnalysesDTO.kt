package org.octopusden.octopus.sonar.client.dto

data class ProjectAnalysisDTO(
    val key: String,
)

data class ProjectAnalysesResponseDTO(
    val analyses: List<ProjectAnalysisDTO>,
)
