package org.octopusden.octopus.sonar.resolver.report

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReportTaskFileLocatorTest {
    private val workDir = createTempDirectory("report-task")

    @AfterTest
    fun cleanUp() {
        workDir.toFile().deleteRecursively()
    }

    private fun taskFile(
        location: String,
        ceTaskId: String = "task-1",
        projectKey: String = "proj",
        modifiedAt: Long = 1_000,
    ): Path {
        val file = workDir.resolve(location)
        file.parent.createDirectories()
        file.writeText(
            """
            projectKey=$projectKey
            serverUrl=https://sonar.example.com
            serverVersion=2025.1
            dashboardUrl=https://sonar.example.com/dashboard?id=$projectKey&branch=master
            ceTaskId=$ceTaskId
            ceTaskUrl=https://sonar.example.com/api/ce/task?id=$ceTaskId
            """.trimIndent(),
        )
        Files.setLastModifiedTime(file, FileTime.fromMillis(modifiedAt))
        return file
    }

    private fun locate(explicitFile: Path? = null) = ReportTaskFileLocator(workDir, explicitFile).locate("proj")

    @Test
    fun `finds the task file of every scanner`() {
        listOf("target/sonar/report-task.txt", "build/sonar/report-task.txt", ".scannerwork/report-task.txt").forEach { location ->
            val file = taskFile(location, ceTaskId = "AY-$location".substringBefore("/"))

            assertEquals("AY-${location.substringBefore("/")}", locate()?.ceTaskId)
            Files.delete(file)
        }
    }

    @Test
    fun `reads the whole task link`() {
        taskFile("build/sonar/report-task.txt")

        assertEquals("https://sonar.example.com/api/ce/task?id=task-1", locate()?.ceTaskUrl)
    }

    @Test
    fun `the most recently modified file wins`() {
        taskFile("target/sonar/report-task.txt", ceTaskId = "older", modifiedAt = 1_000)
        taskFile("build/sonar/report-task.txt", ceTaskId = "newer", modifiedAt = 9_000)
        taskFile(".scannerwork/report-task.txt", ceTaskId = "middle", modifiedAt = 5_000)

        assertEquals("newer", locate()?.ceTaskId)
    }

    @Test
    fun `a file of another project is ignored even when it is newer`() {
        taskFile("target/sonar/report-task.txt", ceTaskId = "ours", modifiedAt = 1_000)
        taskFile("build/sonar/report-task.txt", ceTaskId = "theirs", projectKey = "other", modifiedAt = 9_000)

        assertEquals("ours", locate()?.ceTaskId)
    }

    @Test
    fun `an explicit file replaces the search`() {
        taskFile("build/sonar/report-task.txt", ceTaskId = "default", modifiedAt = 9_000)
        val explicit = taskFile("module/out/report-task.txt", ceTaskId = "explicit")

        assertEquals("explicit", locate(explicit)?.ceTaskId)
    }

    @Test
    fun `a missing explicit file does not fall back to the search`() {
        taskFile("build/sonar/report-task.txt")

        assertNull(locate(workDir.resolve("missing.txt")))
    }

    @Test
    fun `no file gives no task`() {
        assertNull(locate())
    }

    @Test
    fun `a file without a task id gives no task`() {
        taskFile("build/sonar/report-task.txt").writeText("projectKey=proj")

        assertNull(locate())
    }

    @Test
    fun `a file that cannot be parsed is skipped`() {
        taskFile("target/sonar/report-task.txt", ceTaskId = "readable", modifiedAt = 1_000)
        taskFile("build/sonar/report-task.txt", ceTaskId = "\\u12", modifiedAt = 9_000)

        assertEquals("readable", locate()?.ceTaskId)
    }
}
