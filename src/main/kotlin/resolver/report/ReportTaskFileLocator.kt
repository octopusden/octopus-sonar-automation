package org.octopusden.octopus.sonar.resolver.report

import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile

/** The Compute Engine task that a scanner created for one analysis. */
data class ReportTask(
    val ceTaskId: String,
    val ceTaskUrl: String?,
    val projectKey: String?,
)

/**
 * Finds the `report-task.txt` that a scanner left behind.
 *
 * It cannot tell which build wrote the file: `calculate-sonar-params` removes leftovers from
 * [defaultLocations] before the scan.
 */
class ReportTaskFileLocator(
    workDir: Path,
    explicitFile: Path? = null,
) {
    /** Every path [locate] considers. An explicit file replaces the default locations. */
    val locations: List<Path> = explicitFile?.let { listOf(it) } ?: defaultLocations(workDir)

    /** Returns the newest task of [projectKey], or `null` when no location holds one. */
    fun locate(projectKey: String): ReportTask? =
        locations
            .filter { it.isRegularFile() }
            .sortedByDescending { it.getLastModifiedTime() }
            .mapNotNull(::parse)
            .firstOrNull { it.projectKey == null || it.projectKey == projectKey }

    private fun parse(file: Path): ReportTask? {
        val properties = read(file) ?: return null
        val ceTaskId = properties.getProperty("ceTaskId")?.takeIf { it.isNotBlank() } ?: return null
        return ReportTask(
            ceTaskId = ceTaskId,
            ceTaskUrl = properties.getProperty("ceTaskUrl"),
            projectKey = properties.getProperty("projectKey"),
        )
    }

    private fun read(file: Path): Properties? =
        try {
            Properties().apply { file.inputStream().use(::load) }
        } catch (e: IOException) {
            logger.warn("Could not read {}", file, e)
            null
        } catch (e: IllegalArgumentException) {
            logger.warn("Could not parse {}", file, e)
            null
        }

    companion object {
        private val logger = LoggerFactory.getLogger(ReportTaskFileLocator::class.java)

        /** Where the Maven plugin, the Gradle plugin and the scanner CLI write the file. */
        fun defaultLocations(workDir: Path): List<Path> =
            listOf("target/sonar", "build/sonar", ".scannerwork").map { workDir.resolve(it).resolve("report-task.txt") }
    }
}
