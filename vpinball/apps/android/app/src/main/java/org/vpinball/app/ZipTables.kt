package org.vpinball.app

import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.vpinball.app.jni.VPinballLogLevel

/**
 * Support for tables kept zipped in the tables folder (e.g. /sdcard/vpx/MyTable.zip).
 *
 * A zipped table is referenced by a path of the form "<relative zip path>!/<vpx entry inside the zip>",
 * e.g. "Humpty Dumpty.zip!/Humpty Dumpty v3.0.vpx". Files that belong to the table but must outlive the
 * temporary extraction (thumbnail, per-table .ini settings) are stored as "sidecars" next to the zip, named
 * after the .vpx entry (e.g. "Humpty Dumpty v3.0.png", "Humpty Dumpty v3.0.ini").
 *
 * The table is extracted to a temporary folder when played, and the folder is deleted when the player exits.
 */
object ZipTables {
    private const val ZIP_MARKER = ".zip!/"
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg")
    private const val SPACE_MARGIN_BYTES = 64L * 1024 * 1024

    fun isZipFileName(name: String): Boolean = name.substringAfterLast('.', "").equals("zip", ignoreCase = true)

    fun isZipTablePath(path: String): Boolean = path.lowercase().contains(ZIP_MARKER)

    /** Splits "<zip>!/<entry>" into (zip path, entry name). */
    fun split(path: String): Pair<String, String> {
        val index = path.lowercase().indexOf(ZIP_MARKER)
        require(index >= 0) { "Not a zip table path: $path" }
        val zipPath = path.substring(0, index + 4)
        val entry = path.substring(index + ZIP_MARKER.length)
        return zipPath to entry
    }

    fun makePath(zipPath: String, entry: String): String = "$zipPath!/$entry"

    /** Display name / sidecar base name of a zipped table: the .vpx file name without extension. */
    fun entryStem(path: String): String = File(split(path).second).nameWithoutExtension

    /** Path (same base as the zip path, relative or absolute) of a sidecar file stored next to the zip. */
    fun sidecarPath(path: String, extension: String): String {
        val (zipPath, _) = split(path)
        val name = entryStem(path) + extension
        val parent = File(zipPath).parent
        return if (parent.isNullOrEmpty()) name else "$parent/$name"
    }

    private fun isIgnoredEntry(entry: ZipEntry): Boolean {
        val name = entry.name
        return entry.isDirectory || name.startsWith("__MACOSX/") || File(name).name.startsWith("._")
    }

    /** Opens a zip, retrying with the legacy DOS code page used by many Windows zip tools. */
    fun <T> withZip(file: File, block: (ZipFile) -> T): T? {
        for (charset in listOf(Charsets.UTF_8, Charset.forName("Cp437"))) {
            try {
                return ZipFile(file, charset).use { block(it) }
            } catch (_: IllegalArgumentException) {
                // Malformed entry names for this charset, try the next one
            } catch (e: Exception) {
                VPinballManager.log(VPinballLogLevel.ERROR, "Unable to read zip ${file.name}: ${e.message}")
                return null
            }
        }
        return null
    }

    /** Names of the .vpx entries found in the zip. */
    fun listVpxEntries(file: File): List<String> =
        withZip(file) { zip ->
            zip.entries().asSequence().filter { !isIgnoredEntry(it) && it.name.endsWith(".vpx", ignoreCase = true) }.map { it.name }.toList()
        } ?: emptyList()

    fun entryExists(absolutePath: String): Boolean {
        val (zipPath, entry) = split(absolutePath)
        val file = File(zipPath)
        if (!file.isFile) return false
        return withZip(file) { it.getEntry(entry) != null } ?: false
    }

    /** Picks the image in the zip most likely to be the table screenshot. */
    fun findImageEntry(file: File, vpxEntry: String): String? {
        val vpxStem = File(vpxEntry).nameWithoutExtension.lowercase()
        return withZip(file) { zip ->
            zip.entries()
                .asSequence()
                .filter { !isIgnoredEntry(it) && it.name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS }
                .maxWithOrNull(
                    compareBy<ZipEntry> { entry ->
                            val name = File(entry.name).nameWithoutExtension.lowercase()
                            when {
                                name == vpxStem -> 4
                                "screenshot" in name || "screen shot" in name -> 3
                                "playfield" in name || "table" in name -> 2
                                "wheel" in name || "logo" in name -> 0
                                else -> 1
                            }
                        }
                        .thenBy { it.size }
                )
                ?.name
        }
    }

    /** Extracts a single entry to [dest]. */
    fun extractEntry(file: File, entryName: String, dest: File): Boolean =
        withZip(file) { zip ->
            val entry = zip.getEntry(entryName) ?: return@withZip false
            dest.parentFile?.mkdirs()
            val temp = File(dest.parentFile, "${dest.name}.tmp")
            zip.getInputStream(entry).use { input -> FileOutputStream(temp).use { output -> input.copyTo(output, 256 * 1024) } }
            temp.renameTo(dest) || (temp.copyTo(dest, overwrite = true).exists() && temp.delete())
        } ?: false

    /**
     * Extracts the whole zip into [destDir] (protected against entries escaping the folder).
     * Reports progress as 0..100 through [onProgress].
     */
    fun extractAll(file: File, destDir: File, onProgress: ((Int) -> Unit)? = null): Boolean =
        withZip(file) { zip ->
            val entries = zip.entries().asSequence().filter { !isIgnoredEntry(it) }.toList()
            val totalBytes = entries.sumOf { maxOf(it.size, 0L) }

            destDir.mkdirs()
            val available = StatFs(destDir.absolutePath).availableBytes
            if (totalBytes + SPACE_MARGIN_BYTES > available) {
                VPinballManager.log(
                    VPinballLogLevel.ERROR,
                    "Not enough free space to unzip ${file.name}: needs ${totalBytes / (1024 * 1024)} MB, ${available / (1024 * 1024)} MB available",
                )
                return@withZip false
            }

            val canonicalRoot = destDir.canonicalPath + File.separator
            val buffer = ByteArray(256 * 1024)
            var written = 0L
            var lastReported = -1

            for (entry in entries) {
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                    VPinballManager.log(VPinballLogLevel.WARN, "Skipping unsafe zip entry: ${entry.name}")
                    continue
                }
                outFile.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(outFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            val progress = if (totalBytes > 0) ((written * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                            if (progress != lastReported) {
                                lastReported = progress
                                onProgress?.invoke(progress)
                            }
                        }
                    }
                }
            }
            true
        } ?: false
}
