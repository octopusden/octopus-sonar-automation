package org.octopusden.octopus.sonar.resolver.report

import org.apache.velocity.VelocityContext
import org.apache.velocity.app.VelocityEngine
import org.apache.velocity.runtime.RuntimeConstants
import org.apache.velocity.tools.generic.EscapeTool
import org.octopusden.octopus.sonar.dto.ReportData
import org.octopusden.octopus.sonar.dto.ReportHotspotItem
import org.octopusden.octopus.sonar.dto.ReportIssueItem
import org.octopusden.octopus.sonar.util.BranchConstants.PULL_REQUEST_BRANCH_MARKER
import java.io.StringWriter
import java.net.URLEncoder
import java.util.Locale

/**
 * Renders the SAST report HTML from [ReportData] using Apache Velocity templates.
 *
 * Templates:
 * - `templates/sast-report.vm` — report with issues/hotspots
 * - `templates/sast-no-issue-report.vm` — clean report when no issues found
 */
class ReportHtmlRenderer {
    companion object {
        private const val TEMPLATE_REPORT = "templates/sast-report.vm"
        private const val TEMPLATE_NO_ISSUE = "templates/sast-no-issue-report.vm"

        private val SEVERITY_ORDER = listOf("BLOCKER", "HIGH", "MEDIUM", "LOW", "INFO")
    }

    private val engine: VelocityEngine =
        VelocityEngine().apply {
            setProperty(RuntimeConstants.RESOURCE_LOADERS, "classpath")
            setProperty("resource.loader.classpath.class", "org.apache.velocity.runtime.resource.loader.ClasspathResourceLoader")
            setProperty(RuntimeConstants.ENCODING_DEFAULT, "UTF-8")
            setProperty(RuntimeConstants.INPUT_ENCODING, "UTF-8")
            init()
        }

    fun render(data: ReportData): String {
        val hasIssues = data.issues.isNotEmpty() || data.hotspots.isNotEmpty()
        val templatePath = if (hasIssues) TEMPLATE_REPORT else TEMPLATE_NO_ISSUE

        val context = VelocityContext()

        // Shared variables
        context.put("esc", EscapeTool())
        context.put("helper", TemplateHelper(data))
        context.put("componentName", data.componentName)
        context.put("componentVersion", data.componentVersion)
        context.put("repository", data.repository)
        context.put("effortTotal", data.effortTotal)
        context.put("sourceBranch", data.sourceBranch)
        context.put("staleAnalysis", data.staleAnalysis)
        context.put("hasNewerAnalysis", data.hasNewerAnalysis)

        // Quality gate
        val (cssClass, label) = qualityGateDisplay(data.qualityGateStatus, isPrevious = data.staleAnalysis != null)
        context.put("qualityGateCssClass", cssClass)
        context.put("qualityGateLabel", label)

        if (hasIssues) {
            // Summary counts
            val severityCounts = data.issues.groupBy { normalizeSeverity(it.severity) }.mapValues { it.value.size }
            context.put("totalIssueCount", data.issues.size + data.hotspots.size)
            context.put("blockerCount", severityCounts["BLOCKER"] ?: 0)
            context.put("highCount", severityCounts["HIGH"] ?: 0)
            context.put("mediumCount", severityCounts["MEDIUM"] ?: 0)
            context.put("lowCount", severityCounts["LOW"] ?: 0)
            context.put("infoCount", severityCounts["INFO"] ?: 0)
            context.put("hotspotCount", data.hotspots.size)

            // Truncation info (SonarQube 10,000-result limit)
            context.put("issuesTruncated", data.issuesTruncated)
            context.put("totalIssues", "%,d".format(Locale.US, data.totalIssues))
            context.put("hotspotsTruncated", data.hotspotsTruncated)
            context.put("totalHotspots", "%,d".format(Locale.US, data.totalHotspots))
            context.put("sonarMaxResults", "%,d".format(Locale.US, ReportDataFetcher.SONAR_MAX_RESULTS))

            // Issue groups (only groups that have issues)
            val issuesByGroup = data.issues.groupBy { normalizeSeverity(it.severity) }
            val severityGroups =
                SEVERITY_ORDER
                    .filter { issuesByGroup.containsKey(it) }
                    .map { sev ->
                        SeverityGroup(
                            key = sev.lowercase(),
                            name = sev.lowercase().replaceFirstChar { it.uppercase() },
                            issues = issuesByGroup[sev]!!,
                        )
                    }
            context.put("severityGroups", severityGroups)

            // Hotspots
            context.put("hotspots", data.hotspots)
        }

        val writer = StringWriter()
        val template = engine.getTemplate(templatePath, "UTF-8")
        template.merge(context, writer)
        return writer.toString()
    }

    private fun normalizeSeverity(raw: String): String =
        when (raw.uppercase()) {
            "CRITICAL" -> "HIGH"
            "MAJOR" -> "MEDIUM"
            "MINOR" -> "LOW"
            else -> raw.uppercase()
        }

    private fun qualityGateDisplay(
        status: String,
        isPrevious: Boolean,
    ): Pair<String, String> =
        when (status.uppercase()) {
            "OK", "WARN" -> "passed" to if (isPrevious) "Previous quality gate: passed" else "Quality Gate Passed"
            else -> "failed" to if (isPrevious) "Previous quality gate: failed" else "Quality Gate Failed"
        }

    /**
     * Data class representing a severity group for the template.
     */
    data class SeverityGroup(
        val key: String,
        val name: String,
        val issues: List<ReportIssueItem>,
    )

    /**
     * Helper object exposed to the Velocity template for formatting and URL generation.
     */
    class TemplateHelper(
        private val data: ReportData,
    ) {
        fun capitalise(s: String): String = s.lowercase().replaceFirstChar { it.uppercase() }

        fun formatType(type: String): String =
            when (type) {
                "CODE_SMELL" -> "Code Smell - Maintainability"
                "BUG" -> "Bug - Reliability"
                "VULNERABILITY" -> "Vulnerability - Security"
                "SECURITY_HOTSPOT" -> "Security Hotspot"
                else -> type
            }

        fun formatSecurityCategory(category: String): String =
            category
                .replace("_", " ")
                .lowercase()
                .split(" ")
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

        fun ruleUrl(ruleKey: String): String {
            val baseUrl = data.sonarServerUrl.trimEnd('/')
            val encoded = enc(ruleKey)
            return "$baseUrl/coding_rules?rule_key=$encoded&open=$encoded&${branchParam()}"
        }

        fun issueUrl(issue: ReportIssueItem): String {
            val baseUrl = data.sonarServerUrl.trimEnd('/')
            val projectKey = enc(data.sonarProjectKey)
            val issueKey = enc(issue.key)
            return "$baseUrl/project/issues?id=$projectKey&issues=$issueKey&open=$issueKey&${branchParam()}"
        }

        fun allIssuesUrl(): String {
            val baseUrl = data.sonarServerUrl.trimEnd('/')
            val projectKey = enc(data.sonarProjectKey)
            return "$baseUrl/project/issues?id=$projectKey&${branchParam()}&resolved=false"
        }

        fun allHotspotsUrl(): String {
            val baseUrl = data.sonarServerUrl.trimEnd('/')
            val projectKey = enc(data.sonarProjectKey)
            return "$baseUrl/security_hotspots?id=$projectKey&${branchParam()}"
        }

        fun hotspotUrl(hotspot: ReportHotspotItem): String {
            val baseUrl = data.sonarServerUrl.trimEnd('/')
            val projectKey = enc(data.sonarProjectKey)
            val hotspotKey = enc(hotspot.key)
            return "$baseUrl/security_hotspots?id=$projectKey&hotspots=$hotspotKey&${branchParam()}"
        }

        private fun branchParam(): String {
            val branch = data.sourceBranch
            return if (branch.startsWith(PULL_REQUEST_BRANCH_MARKER)) {
                "pullRequest=${enc(branch.removePrefix(PULL_REQUEST_BRANCH_MARKER))}"
            } else {
                "branch=${enc(branch)}"
            }
        }

        private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
    }
}
