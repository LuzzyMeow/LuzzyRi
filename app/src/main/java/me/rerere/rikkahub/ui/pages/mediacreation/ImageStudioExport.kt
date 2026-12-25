package me.rerere.rikkahub.ui.pages.mediacreation

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import java.io.File
import kotlin.coroutines.resume

object ImageStudioExport {
    private const val ALBUM_NAME = "LuzzyRi"

    fun isInsideDirectory(root: File, file: File): Boolean = runCatching {
        val rootPath = root.canonicalFile
        val filePath = file.canonicalFile
        filePath == rootPath || filePath.path.startsWith(rootPath.path + File.separator)
    }.getOrDefault(false)

    suspend fun saveToGallery(
        context: Context,
        file: File,
        mimeType: String,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.isFile) { context.getString(R.string.media_creation_page_file_missing) }
            require(isInsideDirectory(context.filesDir, file)) {
                context.getString(R.string.media_creation_error_save_failed)
            }
            val normalizedMime = mimeType.lowercase().ifBlank { mimeTypeForFile(file) }
            require(normalizedMime.startsWith("image/")) {
                context.getString(R.string.media_creation_error_save_failed)
            }
            val extension = extensionFor(normalizedMime, file.extension)
            val displayName = "LuzzyRi_${System.currentTimeMillis()}.$extension"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(context, file, normalizedMime, displayName)
            } else {
                require(
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED
                ) {
                    context.getString(R.string.media_creation_page_storage_permission_required)
                }
                saveLegacy(context, file, extension)
            }
        }
    }

    fun share(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String? = null,
    ): Boolean {
        if (!file.isFile || !isInsideDirectory(context.filesDir, file)) return false
        val normalizedMime = mimeType.lowercase().ifBlank { mimeTypeForFile(file) }
        if (!normalizedMime.startsWith("image/")) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = normalizedMime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("image", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrElse { false }
    }

    private fun saveWithMediaStore(
        context: Context,
        file: File,
        mimeType: String,
        displayName: String,
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error(context.getString(R.string.media_creation_page_gallery_write_failed))
        try {
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: error(context.getString(R.string.media_creation_page_gallery_write_failed))
            val complete = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, complete, null, null)
            return uri
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    private suspend fun saveLegacy(context: Context, file: File, extension: String): Uri {
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM_NAME)
        if (!directory.exists() && !directory.mkdirs()) {
            error(context.getString(R.string.media_creation_page_gallery_write_failed))
        }
        var target = File(directory, "LuzzyRi_${System.currentTimeMillis()}.$extension")
        var suffix = 1
        while (target.exists()) {
            target = File(directory, "LuzzyRi_${System.currentTimeMillis()}_${suffix++}.$extension")
        }
        file.copyTo(target, overwrite = false)
        return scanMedia(context, target) ?: Uri.fromFile(target)
    }

    private suspend fun scanMedia(context: Context, file: File): Uri? =
        suspendCancellableCoroutine { continuation ->
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null) { _, uri ->
                if (continuation.isActive) continuation.resume(uri)
            }
        }

    private fun mimeTypeForFile(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"

    private fun extensionFor(mimeType: String, fallback: String): String = when (mimeType) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/svg+xml" -> "svg"
        else -> fallback.lowercase().takeIf { it in ALLOWED_EXTENSIONS } ?: "png"
    }

    private val ALLOWED_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "svg")
}
