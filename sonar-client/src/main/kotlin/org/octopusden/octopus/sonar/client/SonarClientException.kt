package org.octopusden.octopus.sonar.client

sealed class SonarClientException(
    message: String,
    cause: Throwable,
) : RuntimeException(message, cause)

/** SonarQube could not be reached or answered with a 5xx status. The same request may succeed later. */
class SonarUnavailableException(
    cause: Throwable,
) : SonarClientException("SonarQube is unavailable: ${cause.message}", cause)

/** SonarQube answered with a 4xx [status]. Repeating the request will not help. */
class SonarRequestRejectedException(
    val status: Int,
    cause: Throwable,
) : SonarClientException("SonarQube rejected the request with HTTP $status: ${cause.message}", cause)
