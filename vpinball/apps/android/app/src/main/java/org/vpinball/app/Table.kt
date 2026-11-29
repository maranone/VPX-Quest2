package org.vpinball.app

import java.io.File
import kotlinx.serialization.Serializable
import org.vpinball.app.jni.VPinballPath

@Serializable
data class Table(
    val uuid: String,
    val name: String,
    val path: String,
    val image: String,
    val createdAt: Long,
    val modifiedAt: Long,
    val lastPlayedAt: Long? = null,
    val isFavorite: Boolean = false,
) {
    val fileName: String
        get() = File(path).name

    val fullPath: String
        get() {
            val tablesPath = VPinballManager.getPath(VPinballPath.TABLES)
            return if (SAFFileSystem.isUsingSAF()) {
                "$tablesPath/$path"
            } else {
                File(tablesPath, path).absolutePath
            }
        }

    val scriptURL: File
        get() = File(fullPath.substringBeforeLast('.') + ".vbs")

    val scriptPath: String
        get() =
            if (SAFFileSystem.isUsingSAF()) {
                path.substringBeforeLast('.') + ".vbs"
            } else {
                scriptURL.absolutePath
            }

    val imagePath: String
        get() {
            val tablesPath = VPinballManager.getPath(VPinballPath.TABLES)
            return if (SAFFileSystem.isUsingSAF()) {
                "$tablesPath/$image"
            } else {
                File(tablesPath, image).absolutePath
            }
        }

    val isZipped: Boolean
        get() = ZipTables.isZipTablePath(path)

    val iniPath: String
        get() {
            val tablesPath = VPinballManager.getPath(VPinballPath.TABLES)
            // Zipped tables keep their settings next to the zip, named after the .vpx
            val iniRelativePath = if (isZipped) ZipTables.sidecarPath(path, ".ini") else path.substringBeforeLast('.') + ".ini"
            return if (SAFFileSystem.isUsingSAF()) {
                "$tablesPath/$iniRelativePath"
            } else {
                File(tablesPath, iniRelativePath).absolutePath
            }
        }
}
