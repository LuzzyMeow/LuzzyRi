package me.rerere.rikkahub.ui.pages.note

import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class NoteFolderRow(
    val folder: NoteFolderEntity,
    val depth: Int,
    val hasChildren: Boolean,
)

private val noteTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

fun formatNoteTime(timestamp: Long): String {
    return noteTimeFormatter.format(Instant.ofEpochMilli(timestamp))
}

/**
 * Turns the flat folder table into indented rows for the folder tree.
 *
 * Orphan folders (whose parent was deleted or is missing) are surfaced at root level instead of
 * disappearing from the workspace.
 */
fun flattenNoteFolders(
    folders: List<NoteFolderEntity>,
    expanded: Set<String>,
): List<NoteFolderRow> {
    if (folders.isEmpty()) return emptyList()
    val knownIds = folders.mapTo(HashSet()) { it.id }
    val byParent = folders.groupBy { folder ->
        folder.parentId?.takeIf { it in knownIds }
    }
    val childrenByParent = byParent.mapValues { (_, items) ->
        items.sortedWith(compareBy({ it.sortOrder }, { it.name.lowercase() }, { it.id }))
    }
    val rows = ArrayList<NoteFolderRow>(folders.size)
    val visited = HashSet<String>()

    fun visit(parentId: String?, depth: Int) {
        childrenByParent[parentId].orEmpty().forEach { folder ->
            if (!visited.add(folder.id)) return@forEach
            val hasChildren = !childrenByParent[folder.id].isNullOrEmpty()
            rows += NoteFolderRow(folder = folder, depth = depth, hasChildren = hasChildren)
            if (folder.id in expanded) {
                visit(folder.id, depth + 1)
            }
        }
    }

    visit(null, 0)
    // Defensive: malformed/cyclic rows still remain reachable.
    folders.sortedWith(compareBy({ it.sortOrder }, { it.name.lowercase() }, { it.id })).forEach { folder ->
        if (folder.id !in visited) {
            rows += NoteFolderRow(folder = folder, depth = 0, hasChildren = false)
        }
    }
    return rows
}
