package org.octopusden.octopus.sonar.resolver.report

import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportTaskFileCleanerTest {
    private val workDir = createTempDirectory("report-task-cleaner")

    @AfterTest
    fun cleanUp() {
        workDir.toFile().deleteRecursively()
    }

    private fun file(location: String): Path =
        workDir.resolve(location).also {
            it.parent.createDirectories()
            it.writeText("ceTaskId=previous-build")
        }

    @Test
    fun `leftover task files are deleted and their neighbours are kept`() {
        val leftovers =
            listOf("target/sonar/report-task.txt", "build/sonar/report-task.txt", ".scannerwork/report-task.txt").map(::file)
        val neighbours = listOf("build/sonar/cache.bin", "build/report-task.txt", "module/build/sonar/report-task.txt").map(::file)

        ReportTaskFileCleaner(workDir).clean()

        leftovers.forEach { assertFalse(it.exists(), "$it should be deleted") }
        neighbours.forEach { assertTrue(it.exists(), "$it should be kept") }
    }

    @Test
    fun `a file that cannot be deleted does not stop the others`() {
        listOf("target/sonar/report-task.txt", "build/sonar/report-task.txt").forEach(::file)
        val attempted = mutableListOf<Path>()

        ReportTaskFileCleaner(workDir) {
            attempted.add(it)
            throw IOException("locked")
        }.clean()

        assertEquals(2, attempted.size)
    }

    @Test
    fun `a clean work directory is left alone`() {
        ReportTaskFileCleaner(workDir.resolve("missing")).clean()

        assertFalse(workDir.resolve("missing").exists())
    }
}
