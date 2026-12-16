package me.rerere.rikkahub.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.dao.NoteBacklinkRow
import me.rerere.rikkahub.data.db.dao.NoteDao
import me.rerere.rikkahub.data.db.dao.NoteOutgoingLinkRow
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.dao.NoteTagRow
import me.rerere.rikkahub.data.db.entity.NoteAttachmentEntity
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.db.entity.NoteLinkEntity
import me.rerere.rikkahub.data.db.entity.NoteTagEntity
import me.rerere.rikkahub.data.notes.NOTE_BACKUP_FORMAT
import me.rerere.rikkahub.data.notes.NOTE_BACKUP_VERSION
import me.rerere.rikkahub.data.notes.NoteBackupAttachment
import me.rerere.rikkahub.data.notes.NoteBackupCodec
import me.rerere.rikkahub.data.notes.NoteBackupFolder
import me.rerere.rikkahub.data.notes.NoteBackupManifest
import me.rerere.rikkahub.data.notes.NoteBackupNote
import me.rerere.rikkahub.data.notes.NoteExportStats
import me.rerere.rikkahub.data.notes.NoteImportEntry
import me.rerere.rikkahub.data.notes.NoteImportStats
import me.rerere.rikkahub.data.notes.NoteImportTree
import me.rerere.rikkahub.data.notes.NoteLocalAssetReplacement
import me.rerere.rikkahub.data.notes.NoteMarkdownParser
import me.rerere.rikkahub.data.notes.NoteRevision
import me.rerere.rikkahub.data.notes.NoteRevisionStore
import me.rerere.rikkahub.data.notes.NoteRevisionSummary
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Offline-first storage for local Markdown notes.
 *
 * Room is the source of truth for note content, folders, tags and link graphs. Attachment payloads
 * are copied into app-private `files/notes/attachments/<noteId>/`; knowledge bases never point at
 * these rows and instead receive an independent copy of the Markdown when explicitly imported.
 */
class NoteRepository(
    private val filesRoot: File,
    private val dao: NoteDao,
    private val revisionStore: NoteRevisionStore = NoteRevisionStore(filesRoot),
) {
    constructor(context: Context, dao: NoteDao) : this(
        filesRoot = context.applicationContext.filesDir,
        dao = dao,
    )

    companion object {
        private const val TAG = "NoteRepository"
        private const val NOTES_DIR = "notes"
        private const val ATTACHMENT_DIR = "attachments"
        private const val IMPORT_STAGING_DIR = "import-staging"
        const val MAX_ATTACHMENT_BYTES = 50L * 1024 * 1024
        private const val MAX_IMPORT_ITEMS = 5000
        private const val MAX_BACKUP_ENTRY_BYTES = 64L * 1024 * 1024
        private const val MAX_BACKUP_TOTAL_BYTES = 256L * 1024 * 1024
        private const val MAX_MANIFEST_CHARS = 8 * 1024 * 1024
        const val DEFAULT_TITLE = "Untitled note"

        fun attachmentUri(attachmentId: String): String = "luzzi-note://attachment/$attachmentId"

        fun noteUri(noteId: String): String = "luzzi-note://note/$noteId"
    }

    // ---- folder/note observation ----

    fun observeFolders(): Flow<List<NoteFolderEntity>> = dao.observeFolders()

    fun observeTags(): Flow<List<String>> = dao.observeAllTags()

    fun observeTagRows(): Flow<List<NoteTagRow>> = dao.observeAllTagRows()

    /**
     * [folderScope] is `null` for all notes, `""` for uncategorized notes, otherwise a folder id.
     */
    fun observeNotes(
        query: String,
        folderScope: String?,
        tag: String?,
        trashed: Boolean,
    ): Flow<List<NoteSummary>> {
        val normalizedQuery = query.trim()
        val pattern = "%${escapeLike(normalizedQuery)}%"
        return dao.observeSummaries(
            query = normalizedQuery,
            pattern = pattern,
            folderScope = folderScope,
            tag = tag?.let { NoteMarkdownParser.normalizeTag(it) },
            trashed = trashed,
        )
    }

    // ---- folders ----

    suspend fun createFolder(name: String, parentId: String? = null): NoteFolderEntity {
        val now = System.currentTimeMillis()
        val validParentId = parentId?.takeIf { dao.getFolder(it) != null }
        val folder = NoteFolderEntity(
            id = UUID.randomUUID().toString(),
            parentId = validParentId,
            name = name.trim().ifBlank { "New folder" },
            sortOrder = dao.maxFolderSortOrder(validParentId) + 1,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertFolder(folder)
        return folder
    }

    suspend fun renameFolder(id: String, name: String) {
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        dao.renameFolder(id, normalized, System.currentTimeMillis())
    }

    /**
     * Deleting a folder never deletes notes. Notes inside the subtree move back to uncategorized
     * and the deleted folder ids are removed together after the move.
     */
    suspend fun deleteFolder(id: String) {
        val folders = dao.listFolders()
        val descendants = mutableSetOf(id)
        var changed = true
        while (changed) {
            changed = false
            folders.forEach { folder ->
                val parentId = folder.parentId
                if (parentId != null && parentId in descendants && folder.id !in descendants) {
                    descendants += folder.id
                    changed = true
                }
            }
        }
        val ids = descendants.toList()
        val now = System.currentTimeMillis()
        dao.deleteFolderTree(ids, now)
    }

    suspend fun moveNoteToFolder(noteId: String, folderId: String?) {
        if (folderId != null && dao.getFolder(folderId) == null) return
        dao.setFolder(noteId, folderId, System.currentTimeMillis())
    }

    // ---- note content ----

    suspend fun getNote(id: String): NoteEntity? = dao.getNote(id)

    suspend fun getStoredTags(noteId: String): List<String> = dao.listTags(noteId)

    suspend fun listActiveNotes(): List<NoteEntity> = dao.listActiveNotes()

    suspend fun listFolders(): List<NoteFolderEntity> = dao.listFolders()

    suspend fun findActiveByTitle(title: String): NoteEntity? {
        val normalized = title.trim()
        if (normalized.isEmpty()) return null
        return dao.findActiveByTitle(normalized)
    }

    suspend fun createNote(
        folderId: String? = null,
        title: String? = null,
        markdown: String = "",
        explicitTags: Collection<String> = emptyList(),
    ): String {
        return saveNote(
            noteId = null,
            folderId = folderId,
            title = title ?: DEFAULT_TITLE,
            markdown = markdown,
            explicitTags = explicitTags,
        )
    }

    /**
     * Saves the note and atomically replaces its tag/link indexes. Notes are always saved locally;
     * no network or knowledge-base operation is part of this path.
     */
    suspend fun saveNote(
        noteId: String?,
        folderId: String?,
        title: String,
        markdown: String,
        explicitTags: Collection<String> = emptyList(),
    ): String {
        return saveNoteInternal(
            noteId = noteId,
            folderId = folderId,
            title = title,
            markdown = markdown,
            explicitTags = explicitTags,
            recordRevision = true,
        )
    }

    private suspend fun saveNoteInternal(
        noteId: String?,
        folderId: String?,
        title: String,
        markdown: String,
        explicitTags: Collection<String>,
        recordRevision: Boolean,
    ): String {
        require(markdown.length <= NoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds ${NoteEntity.MAX_MARKDOWN_LENGTH} characters"
        }
        val now = System.currentTimeMillis()
        val existing = noteId?.let { dao.getNote(it) }
        val existingTags = existing?.let { dao.listTags(it.id) }.orEmpty()
        val id = existing?.id ?: noteId ?: UUID.randomUUID().toString()
        val normalizedTitle = title.trim().ifBlank { DEFAULT_TITLE }
        val normalizedFolderId = folderId
            ?.takeIf { it.isNotBlank() && dao.getFolder(it) != null }
        val extractedTags = NoteMarkdownParser.extractTags(markdown, explicitTags)
        if (existing != null && recordRevision && hasRevisableChange(
                existing = existing,
                existingTags = existingTags,
                title = normalizedTitle,
                markdown = markdown,
                folderId = normalizedFolderId,
                tags = extractedTags,
            )
        ) {
            revisionStore.append(
                NoteRevision(
                    id = NoteRevisionStore.newRevisionId(now),
                    noteId = existing.id,
                    title = existing.title,
                    markdown = existing.markdown,
                    tags = existingTags,
                    folderId = existing.folderId,
                    savedAt = existing.updatedAt,
                    recordedAt = now,
                )
            )
        }
        val note = NoteEntity(
            id = id,
            folderId = normalizedFolderId,
            title = normalizedTitle,
            markdown = markdown,
            excerpt = NoteMarkdownParser.excerpt(markdown),
            isPinned = existing?.isPinned ?: false,
            isTrashed = false,
            trashedAt = null,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )

        val tags = extractedTags.map { tag ->
            NoteTagEntity(noteId = id, tag = tag, createdAt = now)
        }
        val links = buildLiveLinks(id, markdown, now)

        dao.replaceNote(note = note, tags = tags, links = links)
        return id
    }

    suspend fun listNoteRevisions(noteId: String): List<NoteRevisionSummary> {
        return revisionStore.listSummaries(noteId)
    }

    suspend fun getNoteRevision(noteId: String, revisionId: String): NoteRevision? {
        return revisionStore.load(noteId, revisionId)
    }

    /**
     * Restores a saved snapshot while preserving the currently saved version as a new revision.
     * Attachments are not versioned; only title, Markdown, tags and folder revisit history.
     */
    suspend fun restoreNoteRevision(noteId: String, revisionId: String): NoteEntity? {
        val existing = dao.getNote(noteId) ?: return null
        val revision = revisionStore.load(noteId, revisionId) ?: return null
        val now = System.currentTimeMillis()
        val currentTags = dao.listTags(noteId)
        revisionStore.append(
            NoteRevision(
                id = NoteRevisionStore.newRevisionId(now),
                noteId = existing.id,
                title = existing.title,
                markdown = existing.markdown,
                tags = currentTags,
                folderId = existing.folderId,
                savedAt = existing.updatedAt,
                recordedAt = now,
            )
        )
        saveNoteInternal(
            noteId = noteId,
            folderId = revision.folderId,
            title = revision.title,
            markdown = revision.markdown,
            explicitTags = revision.tags,
            recordRevision = false,
        )
        return dao.getNote(noteId)
    }

    private fun hasRevisableChange(
        existing: NoteEntity,
        existingTags: List<String>,
        title: String,
        markdown: String,
        folderId: String?,
        tags: List<String>,
    ): Boolean {
        return existing.title != title ||
            existing.markdown != markdown ||
            existing.folderId != folderId ||
            existingTags.sorted() != tags.sorted()
    }

    private suspend fun buildLiveLinks(
        sourceNoteId: String,
        markdown: String,
        now: Long,
    ): List<NoteLinkEntity> {
        return NoteMarkdownParser.extractLinks(markdown).mapNotNull { ref ->
            val resolved = ref.targetId?.let { targetId ->
                dao.getNote(targetId)?.takeIf { !it.isTrashed }
            } ?: ref.targetTitle.takeIf { it.isNotBlank() }?.let { targetTitle ->
                dao.findActiveByTitle(targetTitle)
            }
            val targetTitle = resolved?.title ?: ref.targetTitle.trim()
            if (resolved == null && targetTitle.isBlank()) return@mapNotNull null
            NoteLinkEntity(
                id = UUID.randomUUID().toString(),
                sourceNoteId = sourceNoteId,
                targetNoteId = resolved?.id,
                targetTitle = targetTitle,
                targetHeading = ref.targetHeading,
                createdAt = now,
            )
        }.distinctBy {
            Triple(it.targetNoteId, it.targetTitle.lowercase(Locale.ROOT), it.targetHeading)
        }
    }

    suspend fun togglePinned(noteId: String) {
        val note = dao.getNote(noteId) ?: return
        dao.setPinned(noteId, !note.isPinned, System.currentTimeMillis())
    }

    // ---- trash ----

    suspend fun trashNote(noteId: String) {
        dao.trash(noteId, System.currentTimeMillis())
    }

    suspend fun restoreNote(noteId: String) {
        dao.restore(noteId, System.currentTimeMillis())
    }

    suspend fun deleteNoteForever(noteId: String) {
        dao.deleteForever(noteId)
        deleteAttachmentDirectory(noteId)
        revisionStore.deleteAll(noteId)
    }

    suspend fun emptyTrash() {
        val trashed = dao.listTrashedNotes()
        dao.deleteAllTrashed()
        trashed.forEach { note ->
            deleteAttachmentDirectory(note.id)
            revisionStore.deleteAll(note.id)
        }
    }

    // ---- links ----

    fun observeBacklinks(noteId: String, title: String): Flow<List<NoteBacklinkRow>> =
        dao.observeBacklinks(noteId, title)

    fun observeOutgoingLinks(noteId: String): Flow<List<NoteOutgoingLinkRow>> =
        dao.observeOutgoingLinks(noteId)

    // ---- attachments ----

    fun observeAttachments(noteId: String): Flow<List<NoteAttachmentEntity>> =
        dao.observeAttachments(noteId)

    suspend fun importAttachment(
        noteId: String,
        displayName: String,
        mime: String?,
        input: InputStream,
    ): NoteAttachmentEntity = withContext(Dispatchers.IO) {
        val attachmentId = UUID.randomUUID().toString()
        val safeName = safeAttachmentName(displayName)
        val relativePath = "$NOTES_DIR/$ATTACHMENT_DIR/$noteId/$attachmentId-$safeName"
        val target = File(filesRoot, relativePath)
        target.parentFile?.mkdirs()
        try {
            var total = 0L
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_ATTACHMENT_BYTES) {
                            throw IllegalArgumentException(
                                "Attachment exceeds ${MAX_ATTACHMENT_BYTES / (1024 * 1024)} MB"
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            val attachment = NoteAttachmentEntity(
                id = attachmentId,
                noteId = noteId,
                displayName = displayName.trim().ifBlank { safeName },
                mime = mime,
                sizeBytes = total,
                relativePath = relativePath,
                createdAt = System.currentTimeMillis(),
            )
            dao.upsertAttachment(attachment)
            attachment
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    suspend fun getAttachment(id: String): NoteAttachmentEntity? = dao.getAttachment(id)

    fun resolveAttachmentFile(attachment: NoteAttachmentEntity): File? {
        val root = File(File(filesRoot, NOTES_DIR), ATTACHMENT_DIR).canonicalFile
        val file = runCatching { File(filesRoot, attachment.relativePath).canonicalFile }.getOrNull()
            ?: return null
        if (!file.path.startsWith(root.path + File.separator)) return null
        return file.takeIf { it.isFile }
    }

    suspend fun deleteAttachment(id: String) {
        val attachment = dao.getAttachment(id) ?: return
        dao.deleteAttachment(id)
        val file = runCatching { File(filesRoot, attachment.relativePath) }.getOrNull()
        if (file != null) {
            withContext(Dispatchers.IO) { runCatching { file.delete() } }
        }
    }

    private suspend fun deleteAttachmentDirectory(noteId: String) {
        val dir = File(File(File(filesRoot, NOTES_DIR), ATTACHMENT_DIR), noteId)
        withContext(Dispatchers.IO) {
            runCatching { if (dir.exists()) dir.deleteRecursively() }
                .onFailure { Logging.log(TAG, "删除笔记附件目录失败：${dir.path}（${it.message}）") }
        }
    }

    // ---- portable SAF backup and folder import ----

    /**
     * Writes a self-contained ZIP containing the active folder tree, Markdown notes, tag metadata
     * and every resolvable attachment. Existing notes are never mutated by this operation.
     */
    suspend fun exportBackup(output: OutputStream): NoteExportStats = withContext(Dispatchers.IO) {
        val folders = dao.listFolders()
        val notes = dao.listActiveNotes()
        val attachmentExports = ArrayList<BackupAttachmentExport>()
        notes.forEach { note ->
            dao.listAttachments(note.id).forEach attachmentLoop@{ attachment ->
                val file = resolveAttachmentFile(attachment) ?: return@attachmentLoop
                val safeName = safeAttachmentName(attachment.displayName)
                val archivePath = "$ATTACHMENT_DIR/${attachment.noteId}/${attachment.id}-$safeName"
                attachmentExports += BackupAttachmentExport(attachment, file, archivePath)
            }
        }
        val manifest = NoteBackupManifest(
            format = NOTE_BACKUP_FORMAT,
            version = NOTE_BACKUP_VERSION,
            exportedAt = System.currentTimeMillis(),
            folders = folders.map { folder ->
                NoteBackupFolder(
                    id = folder.id,
                    parentId = folder.parentId,
                    name = folder.name,
                    sortOrder = folder.sortOrder,
                )
            },
            notes = notes.map { note ->
                NoteBackupNote(
                    id = note.id,
                    folderId = note.folderId,
                    title = note.title,
                    markdownPath = "$NOTES_DIR/${note.id}.md",
                    tags = dao.listTags(note.id),
                    isPinned = note.isPinned,
                    createdAt = note.createdAt,
                    updatedAt = note.updatedAt,
                )
            },
            attachments = attachmentExports.map { export ->
                NoteBackupAttachment(
                    id = export.attachment.id,
                    noteId = export.attachment.noteId,
                    archivePath = export.archivePath,
                    displayName = export.attachment.displayName,
                    mime = export.attachment.mime,
                    sizeBytes = export.file.length(),
                )
            },
        )

        val zip = ZipOutputStream(BufferedOutputStream(output), StandardCharsets.UTF_8)
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write(NoteBackupCodec.encodeManifest(manifest).toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()

        notes.forEach { note ->
            zip.putNextEntry(ZipEntry("$NOTES_DIR/${note.id}.md"))
            zip.write(note.markdown.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        attachmentExports.forEach { export ->
            zip.putNextEntry(ZipEntry(export.archivePath))
            export.file.inputStream().use { input -> input.copyTo(zip, 32 * 1024) }
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()

        NoteExportStats(
            notes = notes.size,
            folders = folders.size,
            attachments = attachmentExports.size,
        )
    }

    /**
     * Imports a backup as fresh IDs so importing never overwrites local notes. The archive is
     * staged and validated, attachments are copied before the database transaction, and partial
     * file copies are removed if the transaction fails.
     */
    suspend fun importBackup(input: InputStream): NoteImportStats = withContext(Dispatchers.IO) {
        val staging = File(File(File(filesRoot, NOTES_DIR), IMPORT_STAGING_DIR), UUID.randomUUID().toString())
        check(staging.mkdirs()) { "Unable to create note import staging directory" }
        val createdFiles = ArrayList<File>()
        var committed = false
        try {
            extractBackup(staging, input)
            val manifestFile = File(staging, "manifest.json")
            require(manifestFile.isFile) { "Backup is missing manifest.json" }
            require(manifestFile.length() <= MAX_MANIFEST_CHARS.toLong()) { "Backup manifest is too large" }
            val manifest = runCatching {
                NoteBackupCodec.decodeManifest(manifestFile.readText(StandardCharsets.UTF_8))
            }.getOrElse { throw IllegalArgumentException("Backup manifest is invalid: ${it.message}") }
            require(manifest.format == NOTE_BACKUP_FORMAT) { "Unsupported note backup format" }
            require(manifest.version == NOTE_BACKUP_VERSION) {
                "Unsupported note backup version ${manifest.version}"
            }
            val stats = commitBackupImport(manifest, staging, createdFiles)
            committed = true
            stats
        } finally {
            if (!committed) {
                createdFiles.forEach { file -> runCatching { file.delete() } }
            }
            runCatching { staging.deleteRecursively() }
        }
    }

    /**
     * Imports Markdown files from SAF or a file tree. Folder hierarchy is recreated under
     * [targetFolderId]; relative image/file links that resolve to selected files are copied as
     * private attachments and rewritten to stable `luzzi-note://` references.
     */
    suspend fun importMarkdownTree(
        tree: NoteImportTree,
        targetFolderId: String? = null,
    ): NoteImportStats = withContext(Dispatchers.IO) {
        require(tree.entries.size <= MAX_IMPORT_ITEMS) {
            "Import contains more than $MAX_IMPORT_ITEMS files"
        }
        val now = System.currentTimeMillis()
        val validTarget = targetFolderId?.takeIf { dao.getFolder(it) != null }
        val entryByPath = LinkedHashMap<String, NoteImportEntry>()
        tree.entries.forEach { entry ->
            val normalized = NoteBackupCodec.normalizeArchivePath(entry.relativePath)
                ?: throw IllegalArgumentException("Unsafe import path: ${entry.relativePath}")
            require(entryByPath.put(normalized, entry) == null) {
                "Duplicate import path: $normalized"
            }
        }

        val allDirectories = LinkedHashSet<String>()
        fun collectDirectories(path: String) {
            var current = path
            while (current.isNotEmpty()) {
                allDirectories += current
                current = current.substringBeforeLast('/', "")
            }
        }
        tree.directories.forEach { raw ->
            val normalized = NoteBackupCodec.normalizeArchivePath(raw)
                ?: throw IllegalArgumentException("Unsafe folder path: $raw")
            collectDirectories(normalized)
        }
        entryByPath.keys.forEach { path ->
            val parent = path.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) collectDirectories(parent)
        }
        require(allDirectories.size <= MAX_IMPORT_ITEMS) {
            "Import contains more than $MAX_IMPORT_ITEMS folders"
        }

        val existingFolders = dao.listFolders()
        val nextSortByParent = HashMap<String?, Int>()
        fun nextSortOrder(parentId: String?): Int {
            val current = nextSortByParent.getOrPut(parentId) {
                (existingFolders.filter { it.parentId == parentId }.maxOfOrNull { it.sortOrder } ?: -1) + 1
            }
            nextSortByParent[parentId] = current + 1
            return current
        }

        val folders = ArrayList<NoteFolderEntity>()
        val folderIdByPath = HashMap<String, String>()
        val rootName = tree.rootName?.trim()?.take(120)?.takeIf { it.isNotBlank() }
        val folderBaseId = if (rootName != null) {
            val rootFolder = NoteFolderEntity(
                id = UUID.randomUUID().toString(),
                parentId = validTarget,
                name = rootName,
                sortOrder = nextSortOrder(validTarget),
                createdAt = now,
                updatedAt = now,
            )
            folders += rootFolder
            rootFolder.id
        } else {
            validTarget
        }

        allDirectories
            .sortedWith(compareBy<String> { it.count { char -> char == '/' } }.thenBy { it })
            .forEach { directory ->
                val parentPath = directory.substringBeforeLast('/', "")
                val parentId = if (parentPath.isEmpty()) {
                    folderBaseId
                } else {
                    folderIdByPath[parentPath] ?: folderBaseId
                }
                val folder = NoteFolderEntity(
                    id = UUID.randomUUID().toString(),
                    parentId = parentId,
                    name = directory.substringAfterLast('/').take(120).ifBlank { "Imported folder" },
                    sortOrder = nextSortOrder(parentId),
                    createdAt = now,
                    updatedAt = now,
                )
                folders += folder
                folderIdByPath[directory] = folder.id
            }

        val createdFiles = ArrayList<File>()
        var totalAttachmentBytes = 0L
        val drafts = ArrayList<ImportedNoteDraft>()
        var committed = false
        try {
            val markdownEntries = entryByPath.filter { (path, entry) -> isMarkdownEntry(entry, path) }
            val availableAssetPaths = entryByPath.keys.filterNot { path ->
                val entry = entryByPath.getValue(path)
                isMarkdownEntry(entry, path)
            }.toSet()

            markdownEntries.forEach { (path, entry) ->
                val markdown = entry.open()?.use { stream ->
                    readUtf8Limited(stream, NoteEntity.MAX_MARKDOWN_LENGTH)
                } ?: throw IllegalArgumentException("Unable to read ${entry.displayName}")
                val noteDirectory = path.substringBeforeLast('/', "")
                val noteId = UUID.randomUUID().toString()
                val attachments = ArrayList<NoteAttachmentEntity>()
                val replacements = HashMap<String, NoteLocalAssetReplacement>()
                val referencedPaths = NoteMarkdownParser.findLocalAssetPaths(
                    markdown = markdown,
                    noteDirectory = noteDirectory,
                    availablePaths = availableAssetPaths,
                )
                referencedPaths.forEach assetLoop@{ assetPath ->
                    val assetEntry = entryByPath[assetPath] ?: return@assetLoop
                    val attachmentId = UUID.randomUUID().toString()
                    val safeName = safeAttachmentName(assetEntry.displayName)
                    val (target, relativePath) = attachmentTarget(noteId, attachmentId, safeName)
                    val assetInput = runCatching { assetEntry.open() }.getOrNull() ?: return@assetLoop
                    val remainingBudget = MAX_BACKUP_TOTAL_BYTES - totalAttachmentBytes
                    require(remainingBudget > 0) { "Imported attachments exceed backup size limit" }
                    val written = copyStreamLimited(
                        input = assetInput,
                        target = target,
                        maxBytes = minOf(MAX_ATTACHMENT_BYTES, remainingBudget),
                    )
                    totalAttachmentBytes += written
                    createdFiles += target
                    val attachment = NoteAttachmentEntity(
                        id = attachmentId,
                        noteId = noteId,
                        displayName = assetEntry.displayName.trim().ifBlank { safeName },
                        mime = assetEntry.mime,
                        sizeBytes = written,
                        relativePath = relativePath,
                        createdAt = now,
                    )
                    attachments += attachment
                    replacements[assetPath] = NoteLocalAssetReplacement(
                        uri = attachmentUri(attachmentId),
                        mime = assetEntry.mime,
                    )
                }
                val rewritten = NoteMarkdownParser.rewriteLocalAssetLinks(
                    markdown = markdown,
                    noteDirectory = noteDirectory,
                    replacements = replacements,
                )
                val title = entry.displayName
                    .substringBeforeLast('.', entry.displayName)
                    .trim()
                    .ifBlank { DEFAULT_TITLE }
                val note = NoteEntity(
                    id = noteId,
                    folderId = if (noteDirectory.isEmpty()) {
                        folderBaseId
                    } else {
                        folderIdByPath[noteDirectory]
                    },
                    title = title,
                    markdown = rewritten,
                    excerpt = NoteMarkdownParser.excerpt(rewritten),
                    isPinned = false,
                    isTrashed = false,
                    trashedAt = null,
                    createdAt = now,
                    updatedAt = now,
                )
                drafts += ImportedNoteDraft(
                    note = note,
                    explicitTags = emptyList(),
                    attachments = attachments,
                )
            }

            val (tags, links) = buildImportedMetadata(drafts, now)
            dao.importNotesPackage(
                folders = folders,
                notes = drafts.map { it.note },
                tags = tags,
                links = links,
                attachments = drafts.flatMap { it.attachments },
            )
            committed = true
            NoteImportStats(
                notes = drafts.size,
                folders = folders.size,
                attachments = drafts.sumOf { it.attachments.size },
            )
        } finally {
            if (!committed) {
                createdFiles.forEach { file -> runCatching { file.delete() } }
            }
        }
    }

    private suspend fun commitBackupImport(
        manifest: NoteBackupManifest,
        staging: File,
        createdFiles: MutableList<File>,
    ): NoteImportStats {
        require(manifest.notes.size <= MAX_IMPORT_ITEMS && manifest.folders.size <= MAX_IMPORT_ITEMS &&
            manifest.attachments.size <= MAX_IMPORT_ITEMS
        ) { "Backup contains too many entries" }
        require(manifest.notes.all { it.id.isNotBlank() }) { "Backup contains a note with no id" }
        require(manifest.notes.map { it.id }.toSet().size == manifest.notes.size) {
            "Backup contains duplicate note ids"
        }
        require(manifest.folders.all { it.id.isNotBlank() }) { "Backup contains a folder with no id" }
        require(manifest.folders.map { it.id }.toSet().size == manifest.folders.size) {
            "Backup contains duplicate folder ids"
        }

        val now = System.currentTimeMillis()
        val newIdByOldNote = manifest.notes.associate { it.id to UUID.randomUUID().toString() }
        val (folders, newFolderIdByOld) = planBackupFolders(manifest.folders, now)

        val attachmentIdByOld = HashMap<String, String>()
        val seenAttachmentIds = HashSet<String>()
        val attachments = ArrayList<NoteAttachmentEntity>()
        var totalAttachmentBytes = 0L
        manifest.attachments.forEach { item ->
            require(item.id.isNotBlank() && seenAttachmentIds.add(item.id)) {
                "Backup contains a duplicate or empty attachment id"
            }
            val newNoteId = newIdByOldNote[item.noteId] ?: return@forEach
            val archivePath = NoteBackupCodec.normalizeArchivePath(item.archivePath)
                ?: throw IllegalArgumentException("Unsafe attachment path: ${item.archivePath}")
            val source = resolveUnder(staging, archivePath)
            if (!source.isFile) return@forEach
            require(source.length() <= MAX_ATTACHMENT_BYTES) { "Attachment ${item.displayName} is too large" }
            val attachmentId = UUID.randomUUID().toString()
            val safeName = safeAttachmentName(item.displayName)
            val (target, relativePath) = attachmentTarget(newNoteId, attachmentId, safeName)
            val remainingBudget = MAX_BACKUP_TOTAL_BYTES - totalAttachmentBytes
            require(remainingBudget > 0) { "Backup attachments exceed size limit" }
            val written = copyFileLimited(
                source = source,
                target = target,
                maxBytes = minOf(MAX_ATTACHMENT_BYTES, remainingBudget),
            )
            totalAttachmentBytes += written
            createdFiles += target
            attachmentIdByOld[item.id] = attachmentId
            attachments += NoteAttachmentEntity(
                id = attachmentId,
                noteId = newNoteId,
                displayName = item.displayName.trim().ifBlank { safeName },
                mime = item.mime?.takeIf { it.isNotBlank() },
                sizeBytes = written,
                relativePath = relativePath,
                createdAt = now,
            )
        }

        val attachmentsByNote = attachments.groupBy { it.noteId }
        val drafts = ArrayList<ImportedNoteDraft>(manifest.notes.size)
        manifest.notes.forEach { note ->
            val markdownPath = NoteBackupCodec.normalizeArchivePath(note.markdownPath)
                ?: throw IllegalArgumentException("Unsafe Markdown path: ${note.markdownPath}")
            val markdownFile = resolveUnder(staging, markdownPath)
            require(markdownFile.isFile) { "Backup is missing Markdown for ${note.title}" }
            var markdown = markdownFile.inputStream().use { stream ->
                readUtf8Limited(stream, NoteEntity.MAX_MARKDOWN_LENGTH)
            }
            markdown = rewriteCustomUris(markdown, "attachment", attachmentIdByOld)
            markdown = rewriteCustomUris(markdown, "note", newIdByOldNote)
            val newId = newIdByOldNote.getValue(note.id)
            val createdAt = note.createdAt.takeIf { it > 0L } ?: now
            val updatedAt = note.updatedAt.takeIf { it >= createdAt } ?: now.coerceAtLeast(createdAt)
            val entity = NoteEntity(
                id = newId,
                folderId = note.folderId?.let(newFolderIdByOld::get),
                title = note.title.trim().ifBlank { DEFAULT_TITLE },
                markdown = markdown,
                excerpt = NoteMarkdownParser.excerpt(markdown),
                isPinned = note.isPinned,
                isTrashed = false,
                trashedAt = null,
                createdAt = createdAt,
                updatedAt = updatedAt,
            )
            drafts += ImportedNoteDraft(
                note = entity,
                explicitTags = note.tags,
                attachments = attachmentsByNote[newId].orEmpty(),
            )
        }

        val (tags, links) = buildImportedMetadata(drafts, now)
        dao.importNotesPackage(
            folders = folders,
            notes = drafts.map { it.note },
            tags = tags,
            links = links,
            attachments = attachments,
        )
        return NoteImportStats(
            notes = drafts.size,
            folders = folders.size,
            attachments = attachments.size,
        )
    }

    private fun planBackupFolders(
        sourceFolders: List<NoteBackupFolder>,
        now: Long,
    ): Pair<List<NoteFolderEntity>, Map<String, String>> {
        val newIdByOld = sourceFolders.associate { it.id to UUID.randomUUID().toString() }
        val byId = sourceFolders.associateBy { it.id }

        val entities = sourceFolders.map { folder ->
            var parentId = folder.parentId?.takeIf { it != folder.id && it in byId }
            var parentNew: String? = null
            if (parentId != null) {
                val visited = HashSet<String>()
                visited += folder.id
                var cursor: String? = parentId
                while (cursor != null && cursor in byId) {
                    if (!visited.add(cursor)) {
                        parentId = null
                        break
                    }
                    cursor = byId[cursor]?.parentId
                }
                if (parentId != null) parentNew = newIdByOld[parentId]
            }
            NoteFolderEntity(
                id = newIdByOld.getValue(folder.id),
                parentId = parentNew,
                name = folder.name.trim().take(120).ifBlank { "Imported folder" },
                sortOrder = folder.sortOrder,
                createdAt = now,
                updatedAt = now,
            )
        }
        return entities to newIdByOld
    }

    private fun buildImportedMetadata(
        drafts: List<ImportedNoteDraft>,
        now: Long,
    ): Pair<List<NoteTagEntity>, List<NoteLinkEntity>> {
        val noteById = drafts.associate { it.note.id to it.note }
        val noteByTitle = LinkedHashMap<String, NoteEntity>()
        drafts.forEach { draft ->
            noteByTitle.putIfAbsent(draft.note.title.lowercase(Locale.ROOT), draft.note)
        }
        val tags = ArrayList<NoteTagEntity>()
        val links = ArrayList<NoteLinkEntity>()
        drafts.forEach { draft ->
            val note = draft.note
            NoteMarkdownParser.extractTags(note.markdown, draft.explicitTags).forEach { tag ->
                tags += NoteTagEntity(noteId = note.id, tag = tag, createdAt = now)
            }
            NoteMarkdownParser.extractLinks(note.markdown).mapNotNull { ref ->
                val resolved = ref.targetId?.let(noteById::get)
                    ?: ref.targetTitle.takeIf { it.isNotBlank() }?.let { title ->
                        noteByTitle[title.lowercase(Locale.ROOT)]
                    }
                val targetTitle = resolved?.title ?: ref.targetTitle.trim()
                if (resolved == null && targetTitle.isBlank()) return@mapNotNull null
                NoteLinkEntity(
                    id = UUID.randomUUID().toString(),
                    sourceNoteId = note.id,
                    targetNoteId = resolved?.id,
                    targetTitle = targetTitle,
                    targetHeading = ref.targetHeading,
                    createdAt = now,
                )
            }.distinctBy {
                Triple(it.targetNoteId, it.targetTitle.lowercase(Locale.ROOT), it.targetHeading)
            }.forEach(links::add)
        }
        return tags to links
    }

    private fun extractBackup(staging: File, input: InputStream) {
        val zip = ZipInputStream(input, StandardCharsets.UTF_8)
        var entryCount = 0
        var totalBytes = 0L
        val seenPaths = HashSet<String>()
        while (true) {
            val entry = zip.nextEntry ?: break
            entryCount += 1
            require(entryCount <= MAX_IMPORT_ITEMS) { "Backup contains more than $MAX_IMPORT_ITEMS entries" }
            if (entry.isDirectory) {
                zip.closeEntry()
                continue
            }
            val normalized = NoteBackupCodec.normalizeArchivePath(entry.name)
                ?: throw IllegalArgumentException("Unsafe backup path: ${entry.name}")
            require(seenPaths.add(normalized)) { "Backup contains duplicate entry ${entry.name}" }
            require(entry.size <= MAX_BACKUP_ENTRY_BYTES) { "Backup entry ${entry.name} is too large" }
            val target = resolveUnder(staging, normalized)
            target.parentFile?.mkdirs()
            var entryBytes = 0L
            target.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    entryBytes += read
                    totalBytes += read
                    require(entryBytes <= MAX_BACKUP_ENTRY_BYTES) {
                        "Backup entry ${entry.name} is too large"
                    }
                    require(totalBytes <= MAX_BACKUP_TOTAL_BYTES) {
                        "Backup exceeds ${MAX_BACKUP_TOTAL_BYTES / (1024 * 1024)} MB uncompressed limit"
                    }
                    output.write(buffer, 0, read)
                }
            }
            zip.closeEntry()
        }
    }

    private fun copyFileLimited(source: File, target: File, maxBytes: Long): Long {
        return source.inputStream().use { input ->
            copyStreamLimited(input, target, maxBytes)
        }
    }

    private fun copyStreamLimited(input: InputStream, target: File, maxBytes: Long): Long {
        target.parentFile?.mkdirs()
        var total = 0L
        try {
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= maxBytes) { "Imported file exceeds size limit" }
                        output.write(buffer, 0, read)
                    }
                }
            }
            return total
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    private fun readUtf8Limited(input: InputStream, maxChars: Int): String {
        val reader = InputStreamReader(input, StandardCharsets.UTF_8)
        val builder = StringBuilder()
        val buffer = CharArray(8192)
        var total = 0
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            total += read
            require(total <= maxChars) { "Markdown exceeds $maxChars characters" }
            builder.append(buffer, 0, read)
        }
        return builder.toString()
    }

    private fun isMarkdownEntry(entry: NoteImportEntry, normalizedPath: String): Boolean {
        val lower = normalizedPath.lowercase(Locale.ROOT)
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return true
        val mime = entry.mime?.lowercase(Locale.ROOT)
        return mime == "text/markdown" || mime == "text/x-markdown"
    }

    private fun attachmentTarget(
        noteId: String,
        attachmentId: String,
        safeName: String,
    ): Pair<File, String> {
        val relativePath = "$NOTES_DIR/$ATTACHMENT_DIR/$noteId/$attachmentId-$safeName"
        val root = File(File(filesRoot, NOTES_DIR), ATTACHMENT_DIR).canonicalFile
        val target = resolveUnder(root, "$noteId/$attachmentId-$safeName")
        return target to relativePath
    }

    private fun resolveUnder(root: File, normalizedPath: String): File {
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, normalizedPath.replace('/', File.separatorChar)).canonicalFile
        require(target.path == canonicalRoot.path || target.path.startsWith(canonicalRoot.path + File.separator)) {
            "Path escapes import root"
        }
        return target
    }

    private fun rewriteCustomUris(
        markdown: String,
        kind: String,
        replacements: Map<String, String>,
    ): String {
        if (replacements.isEmpty()) return markdown
        val regex = Regex("""luzzi-note://${Regex.escape(kind)}/([^\s)\]"'<>]+)""")
        return NoteMarkdownParser.transformMarkdownOutsideCode(markdown) { chunk ->
            regex.replace(chunk) { match ->
                val oldId = match.groupValues[1]
                replacements[oldId]?.let { "luzzi-note://$kind/$it" } ?: match.value
            }
        }
    }

    private fun escapeLike(raw: String): String = buildString(raw.length + 8) {
        raw.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '%' -> append("\\%")
                '_' -> append("\\_")
                else -> append(char)
            }
        }
    }

    private fun safeAttachmentName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_")
            .trim('.')
            .takeLast(96)
        return cleaned.ifBlank { "attachment" }
    }
}

private data class BackupAttachmentExport(
    val attachment: NoteAttachmentEntity,
    val file: File,
    val archivePath: String,
)

private data class ImportedNoteDraft(
    val note: NoteEntity,
    val explicitTags: List<String>,
    val attachments: List<NoteAttachmentEntity>,
)
