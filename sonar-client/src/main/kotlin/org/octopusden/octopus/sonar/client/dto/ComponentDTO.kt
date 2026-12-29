package org.octopusden.octopus.sonar.client.dto

data class ComponentDTO(
    val key: String,
    val analysisDate: String?,
)

data class ComponentResponseDTO(
    val component: ComponentDTO,
)
