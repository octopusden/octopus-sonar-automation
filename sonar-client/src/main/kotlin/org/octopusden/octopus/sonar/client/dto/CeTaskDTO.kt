package org.octopusden.octopus.sonar.client.dto

enum class CeTaskStatus { PENDING, IN_PROGRESS, SUCCESS, FAILED, CANCELED }

data class CeTaskDTO(
    val id: String,
    val status: CeTaskStatus,
    val errorMessage: String?,
    val analysisId: String?,
)

data class CeTaskResponseDTO(
    val task: CeTaskDTO,
)
