package org.vpinball.app

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.vpinball.app.jni.VPinballLogLevel
import org.vpinball.app.util.FileUtils

/**
 * "Portable" Quest build: tables, ROMs and nvram shipped inside the APK under assets/bundle/{tables,roms,nvram}.
 * On first launch (once all files access is granted) they are unpacked into /sdcard/vpx, the same layout the
 * regular build reads (tables at the root, PinMAME files in roms/ and nvram/). Regular builds have no bundle.
 */
object BundleInstaller {
    const val ASSET_DIR = "bundle"

    private val running = AtomicBoolean(false)

    private fun marker(context: Context) = File(context.filesDir, "bundle_installed_${BuildConfig.VERSION_CODE}")

    fun hasBundle(context: Context): Boolean = runCatching { !context.assets.list(ASSET_DIR).isNullOrEmpty() }.getOrDefault(false)

    fun needsInstall(context: Context): Boolean = ExternalStorage.isEnabled() && hasBundle(context) && !marker(context).exists()

    /** Returns true if something was installed. Safe to call repeatedly; only one install runs at a time. */
    suspend fun installIfNeeded(context: Context, onProgress: (Int, String) -> Unit): Boolean {
        if (!needsInstall(context) || !running.compareAndSet(false, true)) return false
        try {
            return withContext(Dispatchers.IO) {
                val assets = context.assets
                val root = ExternalStorage.rootDir
                ExternalStorage.ensureRootDir()

                // (asset path, destination, overwrite-if-different)
                val jobs = mutableListOf<Triple<String, File, Boolean>>()
                fun add(sub: String, dest: File, overwrite: Boolean) {
                    val files = runCatching { assets.list("$ASSET_DIR/$sub") }.getOrNull() ?: return
                    dest.mkdirs()
                    files.forEach { jobs += Triple("$ASSET_DIR/$sub/$it", File(dest, it), overwrite) }
                }
                add("tables", root, true)
                add("roms", File(root, "roms"), true)
                add("nvram", File(root, "nvram"), false) // never overwrite saved high scores / settings

                var failed = 0
                jobs.forEachIndexed { index, (src, dst, overwrite) ->
                    val label = "Installing ${dst.nameWithoutExtension.removeSuffix("_quest")} (${index + 1}/${jobs.size})"
                    onProgress((index * 100) / jobs.size, label)
                    runCatching {
                        val size = runCatching { assets.openFd(src).use { it.length } }.getOrDefault(-1L)
                        if (dst.exists() && (!overwrite || size < 0 || dst.length() == size)) return@runCatching
                        val tmp = File(dst.parentFile, dst.name + ".part")
                        assets.open(src).use { FileUtils.copyFile(it, tmp) }
                        if (dst.exists()) dst.delete()
                        if (!tmp.renameTo(dst)) throw IllegalStateException("rename failed")
                    }
                        .onFailure {
                            failed++
                            VPinballManager.log(VPinballLogLevel.ERROR, "Bundle: unable to install $src - ${it.message}")
                        }
                }

                if (failed == 0) marker(context).writeText("ok")
                VPinballManager.log(VPinballLogLevel.INFO, "Bundle: installed ${jobs.size - failed}/${jobs.size} files into ${root.absolutePath}")
                onProgress(100, "Complete")
                true
            }
        } finally {
            running.set(false)
        }
    }
}
