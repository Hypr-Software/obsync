package com.example.git

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import java.io.File

object StoragePathResolver {

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun resolveTreeUriToPosixPath(context: Context, treeUri: Uri): String? {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }

        if (treeUri.authority != "com.android.externalstorage.documents") {
            return null
        }

        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return null
        val parts = docId.split(":", limit = 2)
        val volumeId = parts.firstOrNull().orEmpty()
        val relativePath = if (parts.size > 1) parts[1] else ""

        val baseDir: File = if (volumeId.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            resolveSecondaryVolumeDirectory(context, volumeId) ?: File("/storage/$volumeId")
        }

        return if (relativePath.isBlank()) {
            baseDir.absolutePath
        } else {
            File(baseDir, relativePath).absolutePath
        }
    }

    private fun resolveSecondaryVolumeDirectory(context: Context, uuid: String): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            val volume = storageManager?.storageVolumes?.firstOrNull {
                it.uuid.equals(uuid, ignoreCase = true)
            }
            val dir = volume?.directory
            if (dir != null) return dir
        }
        val candidate = File("/storage/$uuid")
        return if (candidate.exists()) candidate else null
    }

    fun isDirectoryWritable(path: String): Boolean {
        val dir = File(path)
        if (!dir.exists() && !dir.mkdirs()) return false
        return dir.isDirectory && dir.canWrite()
    }

    /**
     * Returns true if [path] points directly to external storage root or a plain top-level
     * Android folder (e.g., Download, Downloads, Documents, DCIM) rather than a subfolder inside it.
     */
    fun isProtectedPlainFolder(path: String): Boolean {
        val clean = path.trim().trimEnd('/')
        if (clean.isEmpty()) return true
        val dir = runCatching { File(clean).canonicalFile }.getOrElse { File(clean) }
        val primaryRoot = runCatching {
            Environment.getExternalStorageDirectory().canonicalFile
        }.getOrElse { File("/storage/emulated/0") }

        if (dir == primaryRoot) return true

        val parent = dir.parentFile
        // Secondary volume roots look like /storage/<uuid>
        if (parent?.absolutePath == "/storage") return true

        val isTopLevelUnderPrimary = parent == primaryRoot
        val isTopLevelUnderSecondary = parent?.parentFile?.absolutePath == "/storage"
        if (isTopLevelUnderPrimary || isTopLevelUnderSecondary) {
            return dir.name.lowercase() in PROTECTED_PLAIN_TOP_LEVEL_NAMES
        }
        return false
    }

    private val PROTECTED_PLAIN_TOP_LEVEL_NAMES = setOf(
        "download",
        "downloads",
        "documents",
        "desktop",
        "dcim",
        "pictures",
        "music",
        "movies",
        "alarms",
        "notifications",
        "podcasts",
        "ringtones",
        "audiobooks",
        "android",
    )
}
