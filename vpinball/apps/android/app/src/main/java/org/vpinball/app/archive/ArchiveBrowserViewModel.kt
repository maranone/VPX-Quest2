package org.vpinball.app.archive

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vpinball.app.ExternalStorage
import org.vpinball.app.TableManager
import org.vpinball.app.VPinballManager
import org.vpinball.app.jni.VPinballLogLevel

/** One row of the browsable listing. */
data class ArchiveRow(
    val entry: ArchiveOrg.Entry?,
    val folderName: String = "",
    val folderPath: String = "",
    val count: Int = 0,
    val installed: Boolean = false,
    val download: DownloadUiState = DownloadUiState.Idle,
)

sealed interface DownloadUiState {
    data object Idle : DownloadUiState

    data class Queued(val position: Int) : DownloadUiState

    data class Running(val percent: Int, val status: String) : DownloadUiState

    data object Done : DownloadUiState

    data class Failed(val message: String) : DownloadUiState
}

data class ArchiveBrowserUi(
    val collectionId: String? = null,
    /** Folder pseudo-path inside the current collection ("" = collection root). */
    val folder: String = "",
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val rows: List<ArchiveRow> = emptyList(),
)

class ArchiveBrowserViewModel : ViewModel() {
    private val metas = mutableMapOf<String, List<ArchiveOrg.ArchiveFileMeta>>()
    private val entries = mutableMapOf<String, List<ArchiveOrg.Entry>>()

    private val _ui = MutableStateFlow(ArchiveBrowserUi())
    val ui: StateFlow<ArchiveBrowserUi> = _ui.asStateFlow()

    private val downloadStates = mutableMapOf<String, DownloadUiState>()

    fun openCollection(context: Context, collectionId: String) {
        appCtx = context
        _ui.value = _ui.value.copy(collectionId = collectionId, folder = "", query = "", error = null, rows = emptyList())
        loadCollection(context, collectionId, force = false)
    }

    fun backToCollections() {
        _ui.value = ArchiveBrowserUi()
    }

    fun openFolder(path: String) {
        _ui.value = _ui.value.copy(folder = path, query = "")
        rebuildRows()
    }

    fun goUp() {
        val current = _ui.value
        if (current.folder.isEmpty()) {
            backToCollections()
            return
        }
        val parent = current.folder.substringBeforeLast('/', "")
        _ui.value = current.copy(folder = parent)
        rebuildRows()
    }

    fun setQuery(query: String) {
        _ui.value = _ui.value.copy(query = query)
        rebuildRows()
    }

    fun refresh(context: Context) {
        appCtx = context
        _ui.value.collectionId?.let { loadCollection(context, it, force = true) }
    }

    fun download(context: Context, entry: ArchiveOrg.Entry) {
        appCtx = context
        val key = entry.path
        val existing = downloadStates[key]
        if (existing is DownloadUiState.Running || existing is DownloadUiState.Queued || existing is DownloadUiState.Done) return
        queue.addLast(entry)
        downloadStates[key] = DownloadUiState.Queued(queue.size)
        rebuildRows()
        processQueueIfNeeded()
    }

    private val queue = ArrayDeque<ArchiveOrg.Entry>()
    private var processing = false

    private fun processQueueIfNeeded() {
        if (processing) return
        val next = queue.removeFirstOrNull() ?: return
        processing = true
        downloadStates[next.path] = DownloadUiState.Running(0, "Connecting...")
        rebuildRows()
        viewModelScopeLaunch {
            try {
                performDownload(next)
                downloadStates[next.path] = DownloadUiState.Done
            } catch (e: Exception) {
                VPinballManager.log(VPinballLogLevel.ERROR, "Archive download failed for ${next.path}: ${e.message}")
                downloadStates[next.path] = DownloadUiState.Failed(e.message ?: "Download failed")
            }
            processing = false
            queue.forEachIndexed { i, e -> if (downloadStates[e.path] is DownloadUiState.Queued) downloadStates[e.path] = DownloadUiState.Queued(i + 1) }
            processQueueIfNeeded()
        }
    }

    private suspend fun performDownload(entry: ArchiveOrg.Entry) {
        val context = appCtx ?: throw IllegalStateException("no context")
        val key = entry.path
        val destDir = destinationDir(context, entry)
        val isExternalTables = entry.kind == ArchiveOrg.Kind.TABLE && ExternalStorage.isEnabled()

        val file =
            if (isExternalTables) {
                // Quest: land straight in /sdcard/vpx so the file also exists for USB/adb workflows.
                ArchiveOrg.download(entry, destDir) { p, s -> updateDownload(key, DownloadUiState.Running(p, s)) }
            } else {
                // SAF/mobile: download to cache, then reuse the standard import pipeline (packs, naming, index).
                val temp = ArchiveOrg.download(entry, File(context.cacheDir, "archive_dl")) { p, s ->
                    updateDownload(key, DownloadUiState.Running(p, s))
                }
                updateDownload(key, DownloadUiState.Running(100, "Importing..."))
                val imported = TableManager.getInstance().importTable(Uri.fromFile(temp)) { p, s ->
                    updateDownload(key, DownloadUiState.Running(p, s))
                }
                temp.delete()
                if (!imported) throw java.io.IOException("Import failed")
                temp
            }

        if (entry.kind == ArchiveOrg.Kind.ROM) {
            VPinballManager.log(VPinballLogLevel.INFO, "ROM installed: ${file.absolutePath}")
        } else if (isExternalTables) {
            updateDownload(key, DownloadUiState.Running(100, "Scanning library..."))
            TableManager.getInstance().refresh()
        }
    }

    private fun destinationDir(context: Context, entry: ArchiveOrg.Entry): File =
        when {
            entry.kind == ArchiveOrg.Kind.ROM -> context.getExternalFilesDir("pinmame/roms") ?: File(context.filesDir, "roms")
            ExternalStorage.isEnabled() -> ExternalStorage.rootDir
            else -> File(context.cacheDir, "archive_dl")
        }

    private fun loadCollection(context: Context, collectionId: String, force: Boolean) {
        _ui.value = _ui.value.copy(loading = true, error = null)
        viewModelScopeLaunch {
            try {
                if (force || !metas.containsKey(collectionId)) {
                    metas[collectionId] = ArchiveOrg.fetchFiles(context, collectionId, force)
                }
                entries[collectionId] = ArchiveOrg.playableEntries(collectionId, metas.getValue(collectionId))
                recomputeWinners()
                // Pull the other collections in the background so cross-collection duplicate suppression works
                // no matter which one the user opened first.
                for (other in ArchiveOrg.COLLECTIONS.map { it.id } - collectionId) {
                    if (!entries.containsKey(other)) {
                        runCatching {
                            metas[other] = ArchiveOrg.fetchFiles(context, other, false)
                            entries[other] = ArchiveOrg.playableEntries(other, metas.getValue(other))
                        }
                    }
                }
                recomputeWinners()
                _ui.value = _ui.value.copy(loading = false)
                rebuildRows()
            } catch (e: Exception) {
                VPinballManager.log(VPinballLogLevel.ERROR, "Failed to load archive listing $collectionId: ${e.message}")
                _ui.value = _ui.value.copy(loading = false, error = e.message ?: "Failed to load the listing")
            }
        }
    }

    /** identity key -> winning entry (newest mtime; ties prefer the more recent collection). */
    private val winners = mutableMapOf<String, ArchiveOrg.Entry>()

    private fun recomputeWinners() {
        winners.clear()
        for (list in entries.values) {
            for (e in list) {
                if (e.kind != ArchiveOrg.Kind.TABLE) continue
                val key = ArchiveOrg.identityKey(e)
                // Only suppress duplicates when the identity carries a real 4-digit year; a bare title is too
                // weak (distinct recreations/MODs share names) and would wrongly hide tables.
                if (key.endsWith("|")) continue
                val current = winners[key]
                if (
                    current == null ||
                        (e.mtime.toLongOrNull() ?: 0L) > (current.mtime.toLongOrNull() ?: 0L) ||
                        ((e.mtime.toLongOrNull() ?: 0L) == (current.mtime.toLongOrNull() ?: 0L) && e.collectionId != ArchiveOrg.ID_2020)
                ) {
                    winners[key] = e
                }
            }
        }
    }

    private fun isSupersededDuplicate(e: ArchiveOrg.Entry): Boolean =
        e.kind == ArchiveOrg.Kind.TABLE && winners[ArchiveOrg.identityKey(e)]?.let { it.path != e.path || it.collectionId != e.collectionId } == true

    private fun rebuildRows() {
        val current = _ui.value
        val collectionId = current.collectionId ?: return
        val all = entries[collectionId] ?: return
        val context = appCtx ?: return
        val tablesDir = if (ExternalStorage.isEnabled()) ExternalStorage.rootDir.absolutePath else null

        fun installed(e: ArchiveOrg.Entry): Boolean {
            val name = ArchiveOrg.sanitizeName(e.fileName)
            return when (e.kind) {
                ArchiveOrg.Kind.ROM -> File(context.getExternalFilesDir("pinmame/roms") ?: File(context.filesDir, "roms"), name).isFile
                ArchiveOrg.Kind.TABLE ->
                    tablesDir?.let { File(it, name).isFile } == true ||
                        org.vpinball.app.TableManager.getInstance().tables.value.any { it.path.endsWith(name) }
            }
        }

        val rows: List<ArchiveRow> =
            if (current.query.isNotBlank()) {
                val q = current.query.trim().lowercase()
                all.filter { !isSupersededDuplicate(it) && (it.fileName.lowercase().contains(q) || it.path.lowercase().contains(q)) }
                    .sortedBy { it.fileName.lowercase() }
                    .map { ArchiveRow(entry = it, installed = installed(it), download = downloadStates[it.path] ?: DownloadUiState.Idle) }
            } else {
                val prefix = if (current.folder.isEmpty()) "" else "${current.folder}/"
                val inFolder = all.filter { it.path.startsWith(prefix) && !isSupersededDuplicate(it) }
                val subDirs = sortedMapOf<String, Int>()
                val files = mutableListOf<ArchiveOrg.Entry>()
                for (e in inFolder) {
                    val rest = e.path.removePrefix(prefix)
                    val slash = rest.indexOf('/')
                    if (slash >= 0) {
                        val dirName = rest.substring(0, slash)
                        subDirs[dirName] = (subDirs[dirName] ?: 0) + 1
                    } else {
                        files.add(e)
                    }
                }
                val dirRows = subDirs.map { (name, count) -> ArchiveRow(entry = null, folderName = name, folderPath = "$prefix$name", count = count) }
                val fileRows =
                    files.sortedBy { it.fileName.lowercase() }.map {
                        ArchiveRow(entry = it, installed = installed(it), download = downloadStates[it.path] ?: DownloadUiState.Idle)
                    }
                dirRows + fileRows
            }
        _ui.value = current.copy(rows = rows)
    }

    private fun updateDownload(path: String, state: DownloadUiState) {
        downloadStates[path] = state
        // Only touch the flow when the row is visible; rebuildRows reads the map anyway.
        if (_ui.value.rows.any { it.entry?.path == path }) rebuildRows()
    }

    // Remembered from the entry points to avoid pulling Application into DI.
    private var appCtx: Context? = null

    private fun viewModelScopeLaunch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
