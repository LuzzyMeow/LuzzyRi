package me.rerere.rikkahub.data.notes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.entity.NoteEntity
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

@Serializable
data class NoteRevision(
    val id: String,
    val noteId: String,
    val title: String,
    val markdown: String,
    val tags: List<String> = emptyList(),
    val folderId: String? = null,
    val savedAt: Long,
    val recordedAt: Long,
)

data class NoteRevisionSummary(
    val id: String,
    val title: String,
    val excerpt: String,
    val savedAt: Long,
    val charCount: Int,
    val sizeBytes: Long,
)

/**
 * Stores immutable note snapshots as app-private JSON files. Keeping revisions outside Room avoids
 * changing the shared database schema while still surviving process death and reinstalling data
 * restores.
 */
class NoteRevisionStore(
    private val filesRoot: File,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun append(revision: NoteRevision) = withContext(Dispatchers.IO) {
        require(revision.id.matches(safeRevisionIdRegex)) { "Invalid revision id" }
        require(revision.markdown.length <= NoteEntity.MAX_MARKDOWN_LENGTH) {
            "Revision exceeds ${NoteEntity.MAX_MARKDOWN_LENGTH} characters"
        }
        val directory = revisionDirectory(revision.noteId)
        directory.mkdirs()
        val target = File(directory, "${revision.id}.json")
        val temp = File(directory, ".tmp-${UUID.randomUUID()}")
        val encoded = json.encodeToString(NoteRevision.serializer(), revision)
        temp.writeText(encoded, StandardCharsets.UTF_8)
        moveReplacing(temp = temp, target = target)
        target.setLastModified(revision.recordedAt)
        prune(directory)
    }

    suspend fun listSummaries(noteId: String): List<NoteRevisionSummary> = withContext(Dispatchers.IO) {
        revisionFiles(noteId).mapNotNull { file ->
            val revision = runCatching { decodeFile(file) }.getOrNull() ?: return@mapNotNull null
            if (revision.noteId != noteId) return@mapNotNull null
            NoteRevisionSummary(
                id = revision.id,
                title = revision.title,
                excerpt = NoteMarkdownParser.excerpt(revision.markdown, maxLength = 120),
                savedAt = revision.savedAt,
                charCount = revision.markdown.length,
                sizeBytes = file.length(),
            )
        }
    }

    suspend fun load(noteId: String, revisionId: String): NoteRevision? = withContext(Dispatchers.IO) {
        if (!revisionId.matches(safeRevisionIdRegex)) return@withContext null
        val file = File(revisionDirectory(noteId), "$revisionId.json")
        if (!file.isFile) return@withContext null
        runCatching { decodeFile(file) }
            .getOrNull()
            ?.takeIf { it.noteId == noteId }
    }

    suspend fun deleteAll(noteId: String): Unit = withContext(Dispatchers.IO) {
        runCatching {
            val directory = revisionDirectory(noteId)
            val root = revisionsRoot().canonicalFile
            val canonical = directory.canonicalFile
            if (canonical.path.startsWith(root.path + File.separator) && canonical.exists()) {
                canonical.deleteRecursively()
            }
        }
        Unit
    }

    private fun decodeFile(file: File): NoteRevision {
        return json.decodeFromString(NoteRevision.serializer(), file.readText(StandardCharsets.UTF_8))
    }

    private fun revisionFiles(noteId: String): List<File> {
        return revisionDirectory(noteId)
            .listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .sortedByDescending { file ->
                file.name.removeSuffix(".json").substringBefore('-').toLongOrNull() ?: 0L
            }
    }

    private fun prune(directory: File) {
        val files = directory
            .listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .sortedByDescending { file ->
                file.name.removeSuffix(".json").substringBefore('-').toLongOrNull() ?: 0L
            }
        var retained = 0
        var retainedBytes = 0L
        files.forEach { file ->
            val size = file.length()
            val exceedsCount = retained >= MAX_REVISION_COUNT
            val exceedsBytes = retained > 0 && retainedBytes + size > MAX_TOTAL_BYTES
            if (exceedsCount || exceedsBytes) {
                runCatching { file.delete() }
            } else {
                retained += 1
                retainedBytes += size
            }
        }
    }

    private fun revisionDirectory(noteId: String): File {
        val safeDirectory = UUID.nameUUIDFromBytes(noteId.toByteArray(StandardCharsets.UTF_8)).toString()
        return File(revisionsRoot(), safeDirectory)
    }

    private fun revisionsRoot(): File = File(File(filesRoot, "notes"), "revisions")

    private fun moveReplacing(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val MAX_REVISION_COUNT = 30
        const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
        private val safeRevisionIdRegex = Regex("""[A-Za-z0-9._-]{1,160}""")

        fun newRevisionId(now: Long): String = "$now-${UUID.randomUUID()}"
    }
}
