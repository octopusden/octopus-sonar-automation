package org.octopusden.octopus.sonar.client.impl

import com.fasterxml.jackson.core.JsonProcessingException
import feign.FeignException
import feign.RetryableException
import org.octopusden.octopus.sonar.client.SonarClient
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.client.SonarUnreadableAnswerException
import java.io.IOException

private const val HTTP_CLIENT_ERROR = 400
private const val HTTP_SERVER_ERROR = 500

/** Runs [request] and turns Feign's exceptions into the ones [SonarClient] promises. */
internal fun <T> translatingErrors(request: () -> T): T =
    try {
        request()
    } catch (e: FeignException) {
        throw when {
            e.status() >= HTTP_SERVER_ERROR -> SonarUnavailableException(e)
            e.status() >= HTTP_CLIENT_ERROR -> SonarRequestRejectedException(e.status(), e)
            e.isConnectionFailure() -> SonarUnavailableException(e)
            else -> SonarUnreadableAnswerException(e)
        }
    }

/**
 * Check the status first: Feign also throws [RetryableException] for an error answer with a Retry-After header, such as 429.
 * A connection lost while reading the body has the status of the answer, such as 200.
 */
private fun FeignException.isConnectionFailure() =
    this is RetryableException || cause.let { it is IOException && it !is JsonProcessingException }
