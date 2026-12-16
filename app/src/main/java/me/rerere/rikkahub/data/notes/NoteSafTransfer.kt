package me.rerere.rikkahub.data.notes

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import me.rerere.rikkahub.data.repository.NoteRepository

/**
 * Bridges Android's Storage Access Framework to the provider-neutral note import/export APIs.
 * Folder imports keep relative directory names and only open attachment streams when referenced by
 * a Markdown file.
 */
object NoteSafTransfer {
    private const val MAX_TREE_ENTRIES = 5000
    private const val MAX_TREE_DEPTH = 32

    fun readDocumentTree(context: Context, treeUri: Uri): NoteImportTree {
        val resolver = context.contentResolver
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocumentId)
        val rootName = queryDocumentName(resolver, rootUri) ?: "Imported notes"
        val directories = ArrayList<String>()
        val entries = ArrayList<NoteImportEntry>()
        val seenPaths = HashSet<String>()
        var visited = 0

        fun visit(parentDocumentId: String, parentPath: String, depth: Int) {
            if (depth > MAX_TREE_DEPTH) {
                throw IllegalArgumentException("Folder depth exceeds $MAX_TREE_DEPTH levels")
            }
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                parentDocumentId,
            )
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val childDirectories = ArrayList<Pair<String, String>>()
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIndex < 0 || nameIndex < 0 || mimeIndex < 0) return@use
                while (cursor.moveToNext()) {
                    visited += 1
                    if (visited > MAX_TREE_ENTRIES) {
                        throw IllegalArgumentException("Folder contains more than $MAX_TREE_ENTRIES items")
                    }
                    val documentId = cursor.getString(idIndex) ?: continue
                    val rawName = cursor.getString(nameIndex)
                    val mime = cursor.getString(mimeIndex)
                    val name = sanitizeComponent(rawName ?: "Untitled")
                    val path = if (parentPath.isEmpty()) name else "$parentPath/$name"
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (seenPaths.add(path)) {
                            directories += path
                            childDirectories += documentId to path
                        }
                    } else {
                        val uniqueRelativePath = uniquePath(path, seenPaths)
                        entries += NoteImportEntry(
                            relativePath = uniqueRelativePath,
                            displayName = name,
                            mime = mime,
                            open = {
                                runCatching { resolver.openInputStream(documentUri) }.getOrNull()
                            },
                        )
                    }
                }
            }
            childDirectories.forEach { (documentId, path) ->
                visit(documentId, path, depth + 1)
            }
        }

        visit(rootDocumentId, "", 0)
        return NoteImportTree(
            rootName = rootName,
            directories = directories,
            entries = entries,
        )
    }

    fun readDocuments(context: Context, uris: List<Uri>): NoteImportTree {
        val resolver = context.contentResolver
        val entries = ArrayList<NoteImportEntry>()
        val seenPaths = HashSet<String>()
        uris.forEach { uri ->
            val name = sanitizeComponent(
                queryDocumentName(resolver, uri)
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: "Untitled.md"
            )
            val path = uniquePath(name, seenPaths)
            entries += NoteImportEntry(
                relativePath = path,
                displayName = name,
                mime = resolver.getType(uri),
                open = { runCatching { resolver.openInputStream(uri) }.getOrNull() },
            )
        }
        return NoteImportTree(entries = entries)
    }

    suspend fun exportBackup(
        context: Context,
        uri: Uri,
        repository: NoteRepository,
    ): NoteExportStats {
        val output = context.contentResolver.openOutputStream(uri, "w")
            ?: error("Unable to open the selected export file")
        return output.use { stream -> repository.exportBackup(stream) }
    }

    suspend fun importBackup(
        context: Context,
        uri: Uri,
        repository: NoteRepository,
    ): NoteImportStats {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Unable to open the selected backup file")
        return input.use { stream -> repository.importBackup(stream) }
    }

    private fun queryDocumentName(resolver: ContentResolver, uri: Uri): String? {
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return runCatching {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (index >= 0) cursor.getString(index)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()
    }

    private fun sanitizeComponent(raw: String): String {
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_")
            .trim()
            .trim('.')
            .takeLast(160)
        return cleaned.ifBlank { "Untitled" }
    }

    private fun uniquePath(path: String, seen: MutableSet<String>): String {
        if (seen.add(path)) return path
        val extension = path.substringAfterLast('.', "")
        val base = if (extension.isEmpty()) path else path.removeSuffix(".$extension")
        var index = 2
        while (true) {
            val candidate = if (extension.isEmpty()) "$base ($index)" else "$base ($index).$extension"
            if (seen.add(candidate)) return candidate
            index += 1
        }
    }
}
