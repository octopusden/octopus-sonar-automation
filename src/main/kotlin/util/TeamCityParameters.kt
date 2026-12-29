package org.octopusden.octopus.sonar.util

object TeamCityParameters {
    /**
     * Returns the service message that sets a build parameter, or `null` for an empty [value]:
     * TeamCity rejects such a message and leaves the parameter unchanged.
     */
    fun setParameterMessage(
        name: String,
        value: String,
    ): String? =
        value
            .takeIf { it.isNotEmpty() }
            ?.let { "##teamcity[setParameter name='$name' value='${TeamCityEscaper.escape(it)}']" }
}
