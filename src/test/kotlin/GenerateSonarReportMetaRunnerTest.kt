package org.octopusden.octopus.sonar

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class GenerateSonarReportMetaRunnerTest {
    private val metaRunner =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("metarunners/GenerateSonarReport.xml"))
            .documentElement

    private val parameters: Map<String, String> =
        (metaRunner.getElementsByTagName("parameters").item(0) as Element).getElementsByTagName("param").let { nodes ->
            (0 until nodes.length)
                .map { nodes.item(it) as Element }
                .associate { it.getAttribute("name") to it.getAttribute("value") }
        }

    @Test
    fun `the report looks for the task file where the scanner ran`() {
        assertEquals("%WORK_DIR%", parameters["WORK_DIR"])
        assertContains(metaRunner.textContent, "--work-dir \"%WORK_DIR%\"")
    }

    @Test
    fun `an explicit task file is optional`() {
        assertEquals("", parameters["REPORT_TASK_FILE"])
        assertContains(metaRunner.textContent, "--report-task-file \"%REPORT_TASK_FILE%\"")
    }
}
