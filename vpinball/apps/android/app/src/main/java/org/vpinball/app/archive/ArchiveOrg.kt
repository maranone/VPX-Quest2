package org.vpinball.app.archive

import android.content.Context
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.vpinball.app.VPinballManager
import org.vpinball.app.jni.VPinballLogLevel

/**
 * Archive.org table collections browser support: metadata fetch (flat file list with pseudo-directories encoded as
 * '/' in file names), playability filtering (only entries the VPX engine can load are ever shown), and a resumable
 * downloader.
 */
object ArchiveOrg {
    const val ID_2020 = "Visual_Pinball_2020-06-20"
    const val ID_2025 = "Visual-Pinball-Collection-2025-12-29"

    data class Collection(val id: String, val label: String, val blurb: String)

    val COLLECTIONS =
        listOf(
            Collection(ID_2020, "Visual Pinball (June 2020 archive)", "Community archive - VPX-era tables only"),
            Collection(ID_2025, "Visual Pinball Collection (Dec 2025)", "Tables + PinMAME ROMs"),
        )

    const val PREVIEWS_ASSET_DIR = "archive_previews"

    @Serializable
    data class ArchiveFileMeta(
        @SerialName("name") val name: String,
        @SerialName("size") val size: String? = null,
        @SerialName("mtime") val mtime: String? = null,
    )

    @Serializable
    private data class ArchiveMetadataResponse(@SerialName("files") val files: List<ArchiveFileMeta> = emptyList())

    enum class Kind {
        TABLE,
        ROM,
    }

    data class Entry(
        val collectionId: String,
        /** Full archive.org path, e.g. "Visual Pinball [VPXx] PinMame Tables/Foo.zip" */
        val path: String,
        val sizeBytes: Long,
        val kind: Kind,
        val mtime: String = "",
    ) {
        val fileName: String
            get() = path.substringAfterLast('/')
    }

    /**
     * Cross-collection identity for duplicate suppression: "Title" plus the manufacturing year when present, e.g.
     * "AC-DC (Stern 2012) Back In Black LE-1.2-[D_N][FSS].zip" and "AC-DC (Stern 2012)/....vpx" collapse to
     * "ac dc|2012". Newest mtime wins across collections.
     */
    fun identityKey(entry: Entry): String {
        var name = entry.fileName
        val dot = name.lastIndexOf('.')
        if (dot > 0 && name.length - dot <= 5) name = name.substring(0, dot)
        name = name.replace(Regex("\\[[^]]*]"), " ")
        val year = Regex("\\b(1[89]\\d{2}|20\\d{2})\\b").find(name)?.value ?: ""
        val title = name.substringBefore("(").replace(Regex("[^a-z0-9]+"), " ").trim().lowercase()
        return "$title|$year"
    }

    fun kindOf(collectionId: String, path: String): Kind? {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (collectionId) {
            // Only the VPX-era folders are playable in VPX; VP1-7/VP8/VP9/PhysMod/Miscellaneous are never shown.
            ID_2020 -> if (path.startsWith("Visual Pinball [VPXx]") && ext == "zip") Kind.TABLE else null
            ID_2025 ->
                when {
                    path.startsWith("tables/") && ext in setOf("zip", "vpx", "vpz") -> Kind.TABLE
                    path.startsWith("roms/") && ext == "zip" -> Kind.ROM
                    else -> null
                }
            else -> null
        }
    }

    fun playableEntries(collectionId: String, metas: List<ArchiveFileMeta>): List<Entry> =
        metas.mapNotNull { meta ->
            val kind = kindOf(collectionId, meta.name) ?: return@mapNotNull null
            Entry(collectionId, meta.name, meta.size?.toLongOrNull() ?: 0L, kind, meta.mtime ?: "")
        }

    fun downloadUrl(collectionId: String, path: String): String =
        "https://archive.org/download/$collectionId/" +
            path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /** Loads the item file list, cached on disk (the listings are static snapshots, only re-fetched on demand). */
    suspend fun fetchFiles(context: Context, collectionId: String, force: Boolean): List<ArchiveFileMeta> =
        withContext(Dispatchers.IO) {
            val cacheFile = File(context.filesDir, "archive_meta_$collectionId.json")
            if (!force && cacheFile.isFile) {
                try {
                    val cached = JSON.decodeFromString(ArchiveMetadataResponse.serializer(), cacheFile.readText())
                    if (cached.files.isNotEmpty()) return@withContext cached.files
                } catch (e: Exception) {
                    VPinballManager.log(VPinballLogLevel.WARN, "Discarded corrupt archive metadata cache for $collectionId")
                }
            }

            val connection = openConnection("https://archive.org/metadata/$collectionId")
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                val status = connection.responseCode
                if (status != 200) throw IOException("archive.org responded HTTP $status")
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val parsed = JSON.decodeFromString(ArchiveMetadataResponse.serializer(), body)
                if (parsed.files.isEmpty()) throw IOException("archive.org returned no files for $collectionId")
                cacheFile.writeText(body)
                parsed.files
            } finally {
                connection.disconnect()
            }
        }

    /**
     * Downloads one entry into [destDir] with progress+resume. Files land as `<name>.part` and are renamed when
     * complete, so an interrupted download resumes with a Range request.
     */
    suspend fun download(
        entry: Entry,
        destDir: File,
        onProgress: (percent: Int, status: String) -> Unit,
    ): File =
        withContext(Dispatchers.IO) {
            if (!destDir.isDirectory && !destDir.mkdirs()) throw IOException("Cannot create ${destDir.absolutePath}")

            val free = StatFs(destDir.absolutePath).availableBytes
            if (entry.sizeBytes > 0 && free < entry.sizeBytes * 11 / 10) {
                throw IOException("Not enough free space (${formatBytes(free)} free, ${formatBytes(entry.sizeBytes)} needed)")
            }

            val target = uniqueTarget(destDir, sanitizeName(entry.fileName))
            val part = File(destDir, target.name + ".part")

            var start = if (part.isFile) part.length() else 0L
            var attempts = 0
            while (true) {
                attempts++
                try {
                    resumeDownload(downloadUrl(entry.collectionId, entry.path), part, start, entry.sizeBytes, onProgress)
                    break
                } catch (e: IOException) {
                    if (attempts >= 3) throw e
                    start = if (part.isFile) part.length() else 0L
                    onProgress(0, "Retrying (${attempts + 1}/3)...")
                }
            }

            if (entry.sizeBytes > 0 && part.length() != entry.sizeBytes) {
                part.delete()
                throw IOException("Downloaded file is incomplete (${part.length()} of $entry.sizeBytes bytes)")
            }
            if (!part.renameTo(target)) throw IOException("Failed to finalize ${target.name}")
            target
        }

    private fun resumeDownload(
        url: String,
        part: File,
        start: Long,
        total: Long,
        onProgress: (Int, String) -> Unit,
    ) {
        val connection = openConnection(url)
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            if (start > 0) connection.setRequestProperty("Range", "bytes=$start-")
            val status = connection.responseCode
            val from: Long =
                when {
                    status == 206 -> start
                    status == 200 -> {
                        part.delete()
                        0L
                    }
                    else -> throw IOException("archive.org responded HTTP $status")
                }
            val declared = if (status == 206) connection.contentLengthLong + from else connection.contentLengthLong
            val full = if (declared > 0) declared else total

            if (from > 0 && part.length() != from) part.delete()
            FileOutputStream(part, from > 0).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    var done = part.length()
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (full > 0) {
                            val percent = ((done * 100) / full).toInt().coerceAtMost(99)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent, "${formatBytes(done)} / ${formatBytes(full)}")
                            }
                        } else {
                            onProgress(0, "${formatBytes(done)}")
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "vpinball-android/1.0 (VPinballX Quest)")
            setRequestProperty("Accept-Encoding", "identity")
        }

    fun sanitizeName(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9 ._\\[\\](){}#\\-+']"), " ").replace(Regex("\\s+"), " ").trim()
        return if (cleaned.isEmpty() || cleaned.all { it == '.' }) "table.zip" else cleaned
    }

    private fun uniqueTarget(dir: File, fileName: String): File {
        if (!File(dir, fileName).exists()) return File(dir, fileName)
        val stem = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var n = 1
        while (true) {
            val candidate = if (ext.isEmpty()) "$stem ($n)" else "$stem ($n).$ext"
            if (!File(dir, candidate).exists()) return File(dir, candidate)
            n++
        }
    }

    fun formatBytes(bytes: Long): String =
        when {
            bytes >= 1_000_000_000 -> String.format("%.2f GB", bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
            bytes >= 1_000 -> String.format("%.0f KB", bytes / 1000.0)
            else -> "$bytes B"
        }

    /** Stable key for the in-APK low-res preview pack: md5 of "<collectionId>/<path>". */
    fun previewKey(entry: Entry): String {
        val digest = MessageDigest.getInstance("MD5").digest("${entry.collectionId}/${entry.path}".toByteArray())
        return digest.joinToString("") { "%02x".format(it) } + ".webp"
    }

    private val JSON = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
}
