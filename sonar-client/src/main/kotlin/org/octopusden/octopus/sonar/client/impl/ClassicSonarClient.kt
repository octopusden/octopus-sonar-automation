package org.octopusden.octopus.sonar.client.impl

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import feign.Feign
import feign.FeignException
import feign.Logger
import feign.QueryMap
import feign.Request
import feign.RequestLine
import feign.RetryableException
import feign.auth.BasicAuthRequestInterceptor
import feign.jackson.JacksonDecoder
import feign.jackson.JacksonEncoder
import feign.slf4j.Slf4jLogger
import org.octopusden.octopus.sonar.client.SonarClient
import org.octopusden.octopus.sonar.client.SonarRequestRejectedException
import org.octopusden.octopus.sonar.client.SonarUnavailableException
import org.octopusden.octopus.sonar.client.SonarUnreadableAnswerException
import org.octopusden.octopus.sonar.client.dto.CeTaskDTO
import org.octopusden.octopus.sonar.client.dto.CeTaskResponseDTO
import org.octopusden.octopus.sonar.client.dto.ComponentDTO
import org.octopusden.octopus.sonar.client.dto.ComponentResponseDTO
import org.octopusden.octopus.sonar.client.dto.HotspotsResponseDTO
import org.octopusden.octopus.sonar.client.dto.IssuesResponseDTO
import org.octopusden.octopus.sonar.client.dto.MeasuresResponseDTO
import org.octopusden.octopus.sonar.client.dto.QualityGateResponseDTO
import java.io.IOException
import java.util.concurrent.TimeUnit

class ClassicSonarClient(
    private val parametersProvider: SonarClientParametersProvider,
    private val mapper: ObjectMapper = defaultMapper(),
) : SonarClient {
    /**
     * Internal Feign interface using [QueryMap] so that branch vs pull-request
     * routing and optional parameters are handled transparently.
     */
    private interface SonarFeignApi {
        @RequestLine("GET /api/measures/component")
        fun getMeasures(
            @QueryMap params: Map<String, Any>,
        ): MeasuresResponseDTO

        @RequestLine("GET /api/qualitygates/project_status")
        fun getQualityGateStatus(
            @QueryMap params: Map<String, Any>,
        ): QualityGateResponseDTO

        @RequestLine("GET /api/issues/search")
        fun searchIssues(
            @QueryMap params: Map<String, Any>,
        ): IssuesResponseDTO

        @RequestLine("GET /api/hotspots/search")
        fun searchHotspots(
            @QueryMap params: Map<String, Any>,
        ): HotspotsResponseDTO

        @RequestLine("GET /api/ce/task")
        fun getCeTask(
            @QueryMap params: Map<String, Any>,
        ): CeTaskResponseDTO?

        @RequestLine("GET /api/components/show")
        fun getComponent(
            @QueryMap params: Map<String, Any>,
        ): ComponentResponseDTO
    }

    private val api: SonarFeignApi = buildClient()

    override fun getMeasures(
        branch: String,
        component: String,
        metricKeys: String,
    ): MeasuresResponseDTO =
        translatingErrors {
            api.getMeasures(
                branchParams(branch) + mapOf(
                    "component" to component,
                    "metricKeys" to metricKeys,
                ),
            )
        }

    override fun getQualityGateStatus(
        branch: String,
        projectKey: String,
    ): QualityGateResponseDTO =
        translatingErrors {
            api.getQualityGateStatus(
                branchParams(branch) + mapOf("projectKey" to projectKey),
            )
        }

    override fun searchIssues(
        componentKeys: String,
        branch: String,
        resolved: Boolean,
        ps: Int,
        p: Int,
        inNewCodePeriod: Boolean?,
    ): IssuesResponseDTO {
        val params = branchParams(branch) + mutableMapOf<String, Any>(
            "componentKeys" to componentKeys,
            "resolved" to resolved,
            "ps" to ps,
            "p" to p,
        ).also {
            if (inNewCodePeriod != null) it["inNewCodePeriod"] = inNewCodePeriod
        }
        return translatingErrors { api.searchIssues(params) }
    }

    override fun searchHotspots(
        project: String,
        branch: String,
        status: String,
        ps: Int,
        p: Int,
    ): HotspotsResponseDTO =
        translatingErrors {
            api.searchHotspots(
                branchParams(branch) + mapOf(
                    "project" to project,
                    "status" to status,
                    "ps" to ps,
                    "p" to p,
                ),
            )
        }

    override fun getCeTask(id: String): CeTaskDTO =
        translatingErrors { api.getCeTask(mapOf("id" to id)) }?.task
            ?: throw SonarUnreadableAnswerException(IOException("empty body"))

    override fun getComponent(
        branch: String,
        component: String,
    ): ComponentDTO =
        translatingErrors {
            api.getComponent(branchParams(branch) + mapOf("component" to component)).component
        }

    private fun <T> translatingErrors(request: () -> T): T =
        try {
            request()
        } catch (e: RetryableException) {
            throw SonarUnavailableException(e)
        } catch (e: FeignException) {
            throw when {
                e.status() >= HTTP_SERVER_ERROR -> SonarUnavailableException(e)
                e.status() >= HTTP_CLIENT_ERROR -> SonarRequestRejectedException(e.status(), e)
                e.isInterruptedAnswer() -> SonarUnavailableException(e)
                else -> SonarUnreadableAnswerException(e)
            }
        }

    /** Feign reports a connection lost while reading the body with the status of the answer, such as 200. */
    private fun FeignException.isInterruptedAnswer() = cause.let { it is IOException && it !is JsonProcessingException }

    private fun branchParams(branch: String): Map<String, Any> = ClassicSonarClient.branchParams(branch)

    private fun buildClient(): SonarFeignApi =
        Feign
            .builder()
            .requestInterceptor(
                BasicAuthRequestInterceptor(
                    parametersProvider.getUsername(),
                    parametersProvider.getPassword(),
                ),
            ).options(
                Request.Options(
                    parametersProvider.getConnectTimeoutInMillis(),
                    TimeUnit.MILLISECONDS,
                    parametersProvider.getReadTimeoutInMillis(),
                    TimeUnit.MILLISECONDS,
                    true,
                ),
            ).encoder(JacksonEncoder(mapper))
            .decoder(JacksonDecoder(mapper))
            .logger(Slf4jLogger(SonarClient::class.java))
            .logLevel(Logger.Level.BASIC)
            .target(SonarFeignApi::class.java, parametersProvider.getBaseUrl())

    companion object {
        private const val HTTP_CLIENT_ERROR = 400
        private const val HTTP_SERVER_ERROR = 500

        /**
         * Translates a branch identifier into the correct SonarQube query parameter map.
         */
        internal fun branchParams(branch: String): Map<String, Any> =
            if (branch.startsWith("pull-requests/")) {
                mapOf("pullRequest" to branch.substringAfter("pull-requests/"))
            } else {
                mapOf("branch" to branch)
            }

        private fun defaultMapper(): ObjectMapper =
            jacksonObjectMapper().apply {
                configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            }
    }
}
