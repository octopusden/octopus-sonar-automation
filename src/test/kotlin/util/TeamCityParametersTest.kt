package org.octopusden.octopus.sonar.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TeamCityParametersTest {
    @Test
    fun `a value is set and escaped`() {
        assertEquals(
            "##teamcity[setParameter name='SONAR_PROJECT_NAME' value='PS/repo:|[module|]']",
            TeamCityParameters.setParameterMessage("SONAR_PROJECT_NAME", "PS/repo:[module]"),
        )
    }

    @Test
    fun `an empty value has no message, since TeamCity rejects it`() {
        assertNull(TeamCityParameters.setParameterMessage("SONAR_TASK", ""))
    }
}
