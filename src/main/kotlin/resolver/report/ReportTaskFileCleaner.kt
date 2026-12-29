package org.octopusden.octopus.sonar.resolver.report

import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * Deletes `report-task.txt` files of earlier builds, so that [ReportTaskFileLocator] can only find
 * one written by the current build. Must run before the scan.
 */
class ReportTaskFileCleaner(
    private val workDir: Path,
    private val delete: (Path) -> Unit = Files::delete,
) {
    fun clean() =
        ReportTaskFileLocator.defaultLocations(workDir).filter { it.isRegularFile() }.forEach { file ->
            try {
                delete(file)
                logger.info("Deleted {} left by an earlier build", file)
            } catch (e: IOException) {
                logger.warn("Could not delete {} left by an earlier build", file, e)
            }
        }

    companion object {
        private val logger = LoggerFactory.getLogger(ReportTaskFileCleaner::class.java)
    }
}
