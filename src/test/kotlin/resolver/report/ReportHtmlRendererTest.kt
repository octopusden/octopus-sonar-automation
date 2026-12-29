package org.octopusden.octopus.sonar.resolver.report

import org.octopusden.octopus.sonar.dto.ReportData
import org.octopusden.octopus.sonar.dto.ReportIssueItem
import org.octopusden.octopus.sonar.dto.StaleAnalysis
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class ReportHtmlRendererTest {
    private val staleAnalysis = StaleAnalysis(reason = "FAILED", analysisDate = "2026-11-13T10:00:00+0000")

    private val issue =
        ReportIssueItem(
            severity = "HIGH",
            message = "Fix this",
            rule = "java:S1234",
            type = "BUG",
            softwareQuality = "RELIABILITY",
            fileName = "Foo.java",
            line = 42,
            effort = "15min",
            component = "proj:Foo.java",
            key = "AX1",
        )

    private fun render(
        issues: List<ReportIssueItem> = emptyList(),
        qualityGateStatus: String = "OK",
        staleAnalysis: StaleAnalysis? = null,
        hasNewerAnalysis: Boolean = false,
    ) = ReportHtmlRenderer().render(
        ReportData(
            componentName = "my-service",
            componentVersion = "1.0.0",
            repository = "PS/my-service",
            qualityGateStatus = qualityGateStatus,
            effortTotal = "15min",
            issues = issues,
            totalIssues = issues.size,
            issuesTruncated = false,
            hotspots = emptyList(),
            totalHotspots = 0,
            hotspotsTruncated = false,
            sonarServerUrl = "https://sonar.example.com",
            sonarProjectKey = "proj",
            sourceBranch = "master",
            staleAnalysis = staleAnalysis,
            hasNewerAnalysis = hasNewerAnalysis,
        ),
    )

    @Test
    fun `both reports show where old data comes from`() {
        listOf(emptyList(), listOf(issue)).forEach { issues ->
            val html = render(issues, staleAnalysis = staleAnalysis)

            assertContains(html, "id=\"stale-analysis-notice\"")
            assertContains(html, "not processed by SonarQube (FAILED)")
            assertContains(html, "2026-11-13T10:00:00+0000")
        }
    }

    @Test
    fun `the gate of old data is labelled as previous`() {
        assertContains(render(staleAnalysis = staleAnalysis), "Previous quality gate: passed")
        assertContains(render(listOf(issue), "ERROR", staleAnalysis), "Previous quality gate: failed")
    }

    @Test
    fun `old data without issues does not claim the code is clean`() {
        val html = render(staleAnalysis = staleAnalysis)

        assertFalse(html.contains("All code in this branch is clean"))
        assertFalse(html.contains("No new issues found"))
    }

    @Test
    fun `both reports say when a newer analysis arrived and keep the gate label`() {
        listOf(emptyList(), listOf(issue)).forEach { issues ->
            val html = render(issues, hasNewerAnalysis = true)

            assertContains(html, "id=\"newer-analysis-notice\"")
            assertContains(html, "Quality Gate Passed")
        }
    }

    @Test
    fun `the reason is escaped`() {
        val html = render(staleAnalysis = staleAnalysis.copy(reason = "<script>alert(1)</script>"))

        assertFalse(html.contains("<script>alert(1)"))
    }

    @Test
    fun `current data has no notice and keeps its gate label`() {
        listOf(emptyList(), listOf(issue)).forEach { issues ->
            val html = render(issues)

            assertFalse(html.contains("stale-analysis-notice"))
            assertFalse(html.contains("newer-analysis-notice"))
            assertContains(html, "Quality Gate Passed")
        }
        assertContains(render(), "All code in this branch is clean")
    }
}
