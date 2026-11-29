package org.vpinball.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import java.io.File
import org.vpinball.app.jni.VPinballLogLevel

/**
 * Quest: tables live in a plain shared folder (/sdcard/vpx) so they can be copied over USB / ADB / SideQuest
 * without importing. Requires the "All files access" permission (MANAGE_EXTERNAL_STORAGE), which on Quest is
 * granted through the native system permission panel.
 */
object ExternalStorage {
    const val FOLDER_NAME = "vpx"

    private var requestedThisSession = false

    val rootDir: File
        get() = File(Environment.getExternalStorageDirectory(), FOLDER_NAME)

    val rootPath: String
        get() = rootDir.absolutePath

    /** True when the app should read tables from /sdcard/vpx (Quest build with all files access granted). */
    fun isEnabled(): Boolean = BuildConfig.IS_QUEST && hasPermission()

    fun hasPermission(): Boolean = Environment.isExternalStorageManager()

    /** Creates /sdcard/vpx if needed. Returns true if the folder is usable. */
    fun ensureRootDir(): Boolean {
        return try {
            val dir = rootDir
            if (!dir.exists() && !dir.mkdirs()) {
                VPinballManager.log(VPinballLogLevel.ERROR, "Unable to create tables folder: ${dir.absolutePath}")
                return false
            }
            dir.isDirectory && dir.canRead()
        } catch (e: Exception) {
            VPinballManager.log(VPinballLogLevel.ERROR, "Error preparing tables folder: ${e.message}")
            false
        }
    }

    /**
     * Opens the system "All files access" panel for this app if the permission is missing.
     * Only asks once per app session so declining doesn't trap the user in a loop.
     * Returns true if a request was shown.
     */
    fun requestPermissionIfNeeded(activity: Activity): Boolean {
        if (!BuildConfig.IS_QUEST || hasPermission() || requestedThisSession) return false
        requestedThisSession = true

        val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${activity.packageName}"))
        return try {
            activity.startActivity(appIntent)
            true
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                true
            } catch (e: Exception) {
                VPinballManager.log(VPinballLogLevel.ERROR, "Unable to open all files access settings: ${e.message}")
                false
            }
        }
    }
}
