package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.core.net.toFile
import androidx.core.net.toUri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.android.Logging
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.utils.exportImage
import me.rerere.rikkahub.utils.exportImageFile
import me.rerere.rikkahub.utils.getActivity
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class FilesManager(
    private val context: Context,
    private val repository: FilesRepository,
    private val appScope: AppScope,
) {
    companion object {
        private const val TAG = "FilesManager"
    }

    suspend fun saveManagedFromUri(
        folder: String,
        uri: Uri,
        displayName: String? = null,
        mimeType: String? = null,
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        val resolvedName = displayName ?: getFileNameFromUri(uri) ?: "file"
        val resolvedMime = mimeType ?: getFileMimeType(uri) ?: "application/octet-stream"
        val target = createTargetFile(folder, resolvedName, resolvedMime)
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        createManagedFileEntity(
            folder = folder,
            file = target,
            displayName = resolvedName,
            mimeType = resolvedMime,
        )
    }

    suspend fun saveManagedFromBytes(
        folder: String,
        bytes: ByteArray,
        displayName: String,
        mimeType: String = "application/octet-stream",
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        val target = createTargetFile(folder, displayName, mimeType)
        target.writeBytes(bytes)
        createManagedFileEntity(
            folder = folder,
            file = target,
            displayName = displayName,
            mimeType = mimeType,
        )
    }

    suspend fun saveManagedText(
        folder: String,
        text: String,
        displayName: String = "pasted_text.txt",
        mimeType: String = "text/plain",
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        val target = createTargetFile(folder, displayName, mimeType)
        target.writeText(text)
        createManagedFileEntity(
            folder = folder,
            file = target,
            displayName = displayName,
            mimeType = mimeType,
        )
    }

    fun observe(folder: String = FileFolders.UPLOAD): Flow<List<ManagedFileEntity>> =
        repository.listByFolder(folder)

    suspend fun list(folder: String = FileFolders.UPLOAD): List<ManagedFileEntity> =
        repository.listByFolder(folder).first()

    suspend fun get(id: Long): ManagedFileEntity? = repository.getById(id)

    suspend fun getByRelativePath(relativePath: String): ManagedFileEntity? = repository.getByPath(relativePath)

    fun getFile(entity: ManagedFileEntity): File =
        File(context.filesDir, entity.relativePath)

    fun uploadDirectory(): File = File(context.filesDir, FileFolders.UPLOAD)

    /**
     * 将外部 URI 复制到聊天上传目录，并保留每个成功文件对应的原始 URI、显示名和最终 MIME。
     * 调用方不能通过返回列表下标反查原始 URI，因为失败的项会被跳过。
     */
    fun createChatFileCopies(uris: List<Uri>): List<ChatFileCopy> {
        val copies = mutableListOf<ChatFileCopy>()
        uris.forEach { uri ->
            createChatFileCopy(uri)?.let { copies.add(it) }
        }
        return copies
    }

    /**
     * Copy one external/staging URI into the chat upload directory. [displayName] and [mimeType]
     * let callers that already know the user-facing name (e.g. workspace files staged under a
     * temporary UUID filename) keep the original name on the managed file and attachment chip.
     */
    fun createChatFileCopy(
        uri: Uri,
        displayName: String? = null,
        mimeType: String? = null,
    ): ChatFileCopy? {
        val dir = context.filesDir.resolve(FileFolders.UPLOAD)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return runCatching {
            val sourceName = displayName?.trim()?.takeIf { it.isNotEmpty() }
                ?: getFileNameFromUri(uri)
                ?: uri.lastPathSegment
                ?: "file"
            val providerMime = mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: getFileMimeType(uri)
            val file = FileUtils.allocateSafeUploadFile(
                dir = dir,
                displayName = sourceName,
                mimeType = providerMime,
            )
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: error("Failed to open input stream for $uri")
                inputStream.use { input ->
                    file.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (error: Throwable) {
                file.delete()
                throw error
            }
            val sniffedMime = guessMimeType(file, sourceName)
            val guessedMime = FileUtils.resolveUploadMimeType(sourceName, providerMime, sniffedMime)
            trackManagedFile(
                folder = FileFolders.UPLOAD,
                file = file,
                displayName = sourceName,
                mimeType = guessedMime
            )
            ChatFileCopy(
                sourceUri = uri,
                uri = file.toUri(),
                fileName = sourceName,
                mimeType = guessedMime,
            )
        }.onFailure {
            it.printStackTrace()
            Log.e(TAG, "createChatFileCopy: Failed to save file from $uri", it)
            Logging.log(
                TAG,
                "createChatFileCopy: Failed to save file from $uri ${it.message} | ${it.stackTraceToString()}"
            )
        }.getOrNull()
    }

    fun createChatFilesByContents(uris: List<Uri>): List<Uri> =
        createChatFileCopies(uris).map(ChatFileCopy::uri)

    /**
     * 用户头像、角色卡图片与背景等受保护媒体复制到独立目录。
     * 不写 ManagedFileEntity，因此不会出现在文件管理里，也不受上传目录清理影响。
     */
    fun createProtectedFileCopy(
        uri: Uri,
        displayName: String? = null,
        mimeType: String? = null,
    ): Uri? {
        val dir = context.filesDir.resolve(FileFolders.PROTECTED_MEDIA)
        if (!dir.exists()) dir.mkdirs()
        return runCatching {
            val sourceName = displayName?.trim()?.takeIf { it.isNotEmpty() }
                ?: getFileNameFromUri(uri)
                ?: uri.lastPathSegment
                ?: "image.png"
            val sourceMime = mimeType?.trim()?.takeIf { it.isNotEmpty() }
                ?: getFileMimeType(uri)
                ?: runCatching { FileUtils.guessMimeType(File(dir, sourceName), sourceName) }.getOrNull()
            val fileName = buildUuidFileName(displayName = sourceName, mimeType = sourceMime)
            val file = dir.resolve(fileName)
            val input = if (uri.scheme == "file") uri.toFile().inputStream() else context.contentResolver.openInputStream(uri)
            input?.use { stream ->
                file.outputStream().use { output -> stream.copyTo(output) }
            } ?: error("Failed to open input stream for $uri")
            file.toUri()
        }.onFailure {
            Log.e(TAG, "createProtectedFileCopy: Failed to save file from $uri", it)
        }.getOrNull()
    }

    fun createProtectedFilesByByteArrays(
        byteArrays: List<ByteArray>,
        displayName: String = "image.png",
        mimeType: String = "image/png",
    ): List<Uri> {
        val dir = context.filesDir.resolve(FileFolders.PROTECTED_MEDIA)
        if (!dir.exists()) dir.mkdirs()
        return byteArrays.map { bytes ->
            val fileName = buildUuidFileName(displayName = displayName, mimeType = mimeType)
            val file = dir.resolve(fileName)
            file.outputStream().use { it.write(bytes) }
            file.toUri()
        }
    }

    fun isProtectedMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val file = runCatching { Uri.parse(url).toFile() }.getOrNull() ?: return false
        return getRelativePathInFilesDir(file)?.startsWith("${FileFolders.PROTECTED_MEDIA}/") == true
    }

    fun deleteProtectedMedia(url: String?) {
        if (url.isNullOrBlank()) return
        val file = runCatching { Uri.parse(url).toFile() }.getOrNull() ?: return
        val relative = getRelativePathInFilesDir(file) ?: return
        if (relative.startsWith("${FileFolders.PROTECTED_MEDIA}/")) {
            runCatching { file.delete() }
        }
    }

    /** 迁移旧版数据用：返回 URL 指向的上传目录文件；非文件 URL 或不在 upload 下则返回 null。 */
    fun resolveUploadFile(url: String): File? {
        val file = runCatching { Uri.parse(url).toFile() }.getOrNull() ?: return null
        val relative = getRelativePathInFilesDir(file) ?: return null
        return file.takeIf { relative.startsWith("${FileFolders.UPLOAD}/") }
    }

    fun createChatFilesByByteArrays(
        byteArrays: List<ByteArray>,
        displayName: String = "image.png",
        mimeType: String = "image/png",
    ): List<Uri> {
        val newUris = mutableListOf<Uri>()
        val dir = context.filesDir.resolve(FileFolders.UPLOAD)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        byteArrays.forEach { byteArray ->
            val fileName = buildUuidFileName(displayName = displayName, mimeType = mimeType)
            val file = dir.resolve(fileName)
            if (!file.exists()) {
                file.createNewFile()
            }
            val newUri = file.toUri()
            file.outputStream().use { outputStream ->
                outputStream.write(byteArray)
            }
            trackManagedFile(
                folder = FileFolders.UPLOAD,
                file = file,
                displayName = displayName,
                mimeType = mimeType
            )
            newUris.add(newUri)
        }
        return newUris
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun convertBase64ImagePartToLocalFile(message: UIMessage): UIMessage =
        withContext(Dispatchers.IO) {
            message.copy(
                parts = message.parts.map { part ->
                    when (part) {
                        is UIMessagePart.Image -> {
                            if (part.url.startsWith("data:image")) {
                                val sourceByteArray = Base64.decode(part.url.substringAfter("base64,").toByteArray())
                                val bitmap = BitmapFactory.decodeByteArray(sourceByteArray, 0, sourceByteArray.size)
                                val byteArray = FileUtils.compressBitmapToPng(bitmap)
                                val urls = createChatFilesByByteArrays(listOf(byteArray))
                                Log.i(
                                    TAG,
                                    "convertBase64ImagePartToLocalFile: convert base64 img to ${urls.joinToString(", ")}"
                                )
                                part.copy(
                                    url = urls.first().toString(),
                                )
                            } else {
                                part
                            }
                        }

                        else -> part
                    }
                }
            )
        }

    fun deleteChatFiles(uris: List<Uri>) {
        val relativePaths = mutableSetOf<String>()
        uris.filter { it.toString().startsWith("file:") }.forEach { uri ->
            val file = uri.toFile()
            val relative = getRelativePathInFilesDir(file)
            // 受保护媒体由头像/角色卡显式管理，不随会话消息删除或清理
            if (relative != null && relative.startsWith("${FileFolders.PROTECTED_MEDIA}/")) return@forEach
            relative?.let { relativePaths.add(it) }
            if (file.exists()) {
                file.delete()
            }
        }
        if (relativePaths.isNotEmpty()) {
            appScope.launch(Dispatchers.IO) {
                relativePaths.forEach { path ->
                    repository.deleteByPath(path)
                }
            }
        }
    }

    suspend fun countChatFiles(): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val dir = context.filesDir.resolve(FileFolders.UPLOAD)
        if (!dir.exists()) {
            return@withContext Pair(0, 0)
        }
        val files = dir.listFiles() ?: return@withContext Pair(0, 0)
        val count = files.size
        val size = files.sumOf { it.length() }
        Pair(count, size)
    }

    // 粘贴超长文本时转成 Markdown 文件（供一键还原回输入框）
    fun createChatTextFile(
        text: String,
        displayName: String = "pasted_text.md",
        mimeType: String = "text/markdown",
    ): UIMessagePart.Document {
        val dir = context.filesDir.resolve(FileFolders.UPLOAD)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val fileName = buildUuidFileName(displayName = displayName, mimeType = mimeType)
        val file = dir.resolve(fileName)
        file.writeText(text)
        trackManagedFile(
            folder = FileFolders.UPLOAD,
            file = file,
            displayName = displayName,
            mimeType = mimeType
        )
        return UIMessagePart.Document(
            url = file.toUri().toString(),
            fileName = displayName,
            mime = mimeType
        )
    }

    fun getImagesDir(): File {
        val dir = context.filesDir.resolve("images")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun createImageFileFromBase64(base64Data: String, filePath: String): File {
        val data = if (base64Data.startsWith("data:image")) {
            base64Data.substringAfter("base64,")
        } else {
            base64Data
        }

        val byteArray = Base64.decode(data.toByteArray())
        val file = File(filePath)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArray)
        return file
    }

    fun listImageFiles(): List<File> {
        val imagesDir = getImagesDir()
        return imagesDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in listOf("png", "jpg", "jpeg", "webp") }
            ?.toList()
            ?: emptyList()
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun saveMessageImage(activityContext: Context, image: String) = withContext(Dispatchers.IO) {
        val activity = requireNotNull(activityContext.getActivity()) { "Activity not found" }
        when {
            image.startsWith("data:image") -> {
                val byteArray = Base64.decode(image.substringAfter("base64,").toByteArray())
                val bitmap = BitmapFactory.decodeByteArray(byteArray, 0, byteArray.size)
                activityContext.exportImage(activity, bitmap)
            }

            image.startsWith("file:") -> {
                val file = image.toUri().toFile()
                activityContext.exportImageFile(activity, file)
            }

            image.startsWith("/") -> {
                activityContext.exportImageFile(activity, File(image))
            }

            image.startsWith("http") -> {
                runCatching {
                    val url = URL(image)
                    val connection = url.openConnection() as HttpURLConnection
                    connection.connect()

                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        val bitmap = BitmapFactory.decodeStream(connection.inputStream)
                        activityContext.exportImage(activity, bitmap)
                    } else {
                        Log.e(
                            TAG,
                            "saveMessageImage: Failed to download image from $image, response code: ${connection.responseCode}"
                        )
                    }
                }.getOrNull()
            }

            else -> error("Invalid image format")
        }
    }

    suspend fun syncFolder(folder: String = FileFolders.UPLOAD): SyncResult = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, folder)
        val diskFiles = if (dir.exists()) {
            dir.listFiles()?.filter { it.isFile }
                ?: return@withContext SyncResult(inserted = 0, removed = 0)
        } else {
            emptyList()
        }

        // 磁盘 -> 数据库：补录尚未登记的文件
        var inserted = 0
        val diskRelativePaths = HashSet<String>()
        diskFiles.forEach { file ->
            val relativePath = "${folder}/${file.name}"
            diskRelativePaths.add(relativePath)
            val existing = repository.getByPath(relativePath)
            if (existing == null) {
                val now = System.currentTimeMillis()
                val displayName = file.name
                val mimeType = guessMimeType(file, displayName)
                repository.insert(
                    ManagedFileEntity(
                        folder = folder,
                        relativePath = relativePath,
                        displayName = displayName,
                        mimeType = mimeType,
                        sizeBytes = file.length(),
                        createdAt = file.lastModified().takeIf { it > 0 } ?: now,
                        updatedAt = now,
                    )
                )
                inserted += 1
            }
        }

        // 数据库 -> 磁盘：清理文件已不存在的孤儿记录
        var removed = 0
        repository.listByFolder(folder).first().forEach { entity ->
            if (entity.relativePath !in diskRelativePaths && !getFile(entity).isFile) {
                removed += repository.deleteByPath(entity.relativePath)
            }
        }

        SyncResult(inserted = inserted, removed = removed)
    }

    suspend fun delete(id: Long, deleteFromDisk: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        val entity = repository.getById(id) ?: return@withContext false
        if (deleteFromDisk) {
            runCatching { getFile(entity).delete() }
        }
        repository.deleteById(id) > 0
    }

    suspend fun deleteAll(folder: String = FileFolders.UPLOAD): Boolean = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, folder)
        val entries = dir.listFiles()
        if (dir.exists() && entries == null) {
            return@withContext false
        }

        var allDeletedFromDisk = true
        entries.orEmpty().forEach { entry ->
            if (!runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                allDeletedFromDisk = false
            }
        }

        if (allDeletedFromDisk) {
            repository.deleteByFolder(folder)
            return@withContext true
        }

        repository.listByFolder(folder).first().forEach { entity ->
            if (!getFile(entity).exists()) {
                repository.deleteById(entity.id)
            }
        }
        false
    }

    suspend fun deleteOlderThan(
        folder: String = FileFolders.UPLOAD,
        cutoffMillis: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        var allDeleted = true
        repository.listByFolder(folder).first()
            .filter { it.createdAt < cutoffMillis }
            .forEach { entity ->
                val file = getFile(entity)
                val deletedFromDisk = !file.exists() || runCatching {
                    file.deleteRecursively()
                }.getOrDefault(false)

                if (deletedFromDisk) {
                    if (repository.deleteById(entity.id) == 0) {
                        allDeleted = false
                    }
                } else {
                    allDeleted = false
                }
            }
        allDeleted
    }

    private fun createTargetFile(folder: String, displayName: String, mimeType: String?): File {
        val dir = File(context.filesDir, folder)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, FileUtils.buildUuidFileName(displayName = displayName, mimeType = mimeType))
    }

    private fun buildUuidFileName(displayName: String?, mimeType: String?): String =
        FileUtils.buildUuidFileName(displayName, mimeType)

    private suspend fun createManagedFileEntity(
        folder: String,
        file: File,
        displayName: String,
        mimeType: String,
    ): ManagedFileEntity {
        val now = System.currentTimeMillis()
        return repository.insert(
            ManagedFileEntity(
                folder = folder,
                relativePath = buildRelativePath(folder, file),
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = file.length(),
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    private fun trackManagedFile(folder: String, file: File, displayName: String, mimeType: String) {
        appScope.launch(Dispatchers.IO) {
            runCatching {
                ensureManagedFile(folder = folder, file = file, displayName = displayName, mimeType = mimeType)
            }.onFailure {
                Log.e(TAG, "trackManagedFile: Failed to track file ${file.absolutePath}", it)
                Logging.log(
                    TAG,
                    "trackManagedFile: Failed to track file ${file.absolutePath} ${it.message} | ${it.stackTraceToString()}"
                )
            }
        }
    }

    /**
     * 同步确认文件已进入 managed_files 表，供需要立即按托管 displayName 校验归属的调用方使用
     * （例如画图工具完成后模型紧接着调用 draw_image_show）。
     */
    suspend fun ensureManagedFile(
        folder: String,
        file: File,
        displayName: String,
        mimeType: String,
    ) = withContext(Dispatchers.IO) {
        val relativePath = buildRelativePath(folder, file)
        val existing = repository.getByPath(relativePath)
        if (existing == null) {
            createManagedFileEntity(folder, file, displayName, mimeType)
        } else if (existing.displayName != displayName || existing.mimeType != mimeType) {
            repository.insert(
                existing.copy(
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = file.length(),
                    updatedAt = System.currentTimeMillis(),
                )
            )
        }
    }

    private fun buildRelativePath(folder: String, file: File): String =
        FileUtils.buildRelativePath(folder, file)

    private fun getRelativePathInFilesDir(file: File): String? =
        FileUtils.getRelativePathInFilesDir(context.filesDir, file)

    fun getFileNameFromUri(uri: Uri): String? =
        FileUtils.getFileNameFromUri(context, uri)

    fun getFileMimeType(uri: Uri): String? =
        FileUtils.getFileMimeType(context, uri)

    private fun guessMimeType(file: File, fileName: String): String =
        FileUtils.guessMimeType(file, fileName)
}

data class ChatFileCopy(
    val sourceUri: Uri,
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
)

internal fun resolveAttachmentMimeType(contentMime: String?, guessedMime: String?): String {
    val normalizedContent = contentMime
        ?.trim()
        ?.lowercase()
        ?.substringBefore(';')
        ?.takeIf { it.isNotEmpty() && it != "*/*" }
    val concreteContent = normalizedContent?.takeIf { it != "application/octet-stream" }
    if (concreteContent != null) return concreteContent
    return guessedMime
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() && it != "*/*" }
        ?: "application/octet-stream"
}

data class SyncResult(
    val inserted: Int,
    val removed: Int,
)

object FileFolders {
    const val UPLOAD = "upload"
    const val PROTECTED_MEDIA = "protected_media"
    const val SKILLS = "skills"
    const val BUILTIN_SKILLS = "builtin_skills"
    const val FONTS = "fonts"
    const val TOOL_OUTPUTS = "tool_outputs"
    const val MEDIA_CREATION = "media_creation"
    const val CRAFT = "craft"
}

suspend fun FilesManager.saveUploadFromUri(
    uri: Uri,
    displayName: String? = null,
    mimeType: String? = null,
): ManagedFileEntity = saveManagedFromUri(
    folder = FileFolders.UPLOAD,
    uri = uri,
    displayName = displayName,
    mimeType = mimeType,
)

suspend fun FilesManager.saveUploadFromBytes(
    bytes: ByteArray,
    displayName: String,
    mimeType: String = "application/octet-stream",
): ManagedFileEntity = saveManagedFromBytes(
    folder = FileFolders.UPLOAD,
    bytes = bytes,
    displayName = displayName,
    mimeType = mimeType,
)

suspend fun FilesManager.saveUploadText(
    text: String,
    displayName: String = "pasted_text.txt",
    mimeType: String = "text/plain",
): ManagedFileEntity = saveManagedText(
    folder = FileFolders.UPLOAD,
    text = text,
    displayName = displayName,
    mimeType = mimeType,
)
