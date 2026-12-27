package me.rerere.rikkahub.ui.pages.extensions.skills

import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.skills.normalizeMetadataMap

private enum class MetadataValueKind {
    STRING,
    NUMBER,
    BOOLEAN,
    OBJECT,
    LIST,
}

private data class MetadataEditRequest(
    val parentPath: List<String>,
    val editingKey: String? = null,
    val initialValue: Any? = null,
    val siblingKeys: Set<String> = emptySet(),
)

@Composable
internal fun MetadataTreeEditor(
    metadata: Map<String, Any?>,
    onMetadataChange: (Map<String, Any?>) -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
) {
    var request by remember { mutableStateOf<MetadataEditRequest?>(null) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!readOnly) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = {
                    request = MetadataEditRequest(parentPath = emptyList(), siblingKeys = metadata.keys)
                }) {
                    Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.metadata_tree_add_field),
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
        if (metadata.isEmpty()) {
            Text(
                text = stringResource(R.string.metadata_tree_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(8.dp),
            )
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    MetadataRows(
                        entries = metadata,
                        parentPath = emptyList(),
                        depth = 0,
                        readOnly = readOnly,
                        onAddChild = { path, keys ->
                            request = MetadataEditRequest(parentPath = path, siblingKeys = keys)
                        },
                        onEdit = { path, key, value, keys ->
                            request = MetadataEditRequest(
                                parentPath = path,
                                editingKey = key,
                                initialValue = value,
                                siblingKeys = keys,
                            )
                        },
                        onDelete = { path, key ->
                            onMetadataChange(
                                updateMapAtPath(metadata, path) { it - key }
                            )
                        },
                    )
                }
            }
        }
    }

    request?.let { current ->
        MetadataFieldDialog(
            request = current,
            onDismiss = { request = null },
            onConfirm = { key, value ->
                val updated = updateMapAtPath(metadata, current.parentPath) { parent ->
                    val cleaned = if (
                        current.editingKey != null &&
                        current.editingKey != key
                    ) {
                        parent - current.editingKey
                    } else {
                        parent
                    }
                    cleaned + (key to value)
                }
                onMetadataChange(updated)
                request = null
            },
        )
    }
}

@Composable
private fun MetadataRows(
    entries: Map<String, Any?>,
    parentPath: List<String>,
    depth: Int,
    readOnly: Boolean,
    onAddChild: (List<String>, Set<String>) -> Unit,
    onEdit: (List<String>, String, Any?, Set<String>) -> Unit,
    onDelete: (List<String>, String) -> Unit,
) {
    entries.toSortedMap().forEach { (key, value) ->
        if (value is Map<*, *>) {
            val childMap = normalizeMetadataMap(value)
            val currentPath = parentPath + key
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (12 + depth * 16).dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    HugeIcons.Folder01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.metadata_tree_object, childMap.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!readOnly) {
                    IconButton(
                        onClick = { onAddChild(currentPath, childMap.keys) },
                    ) {
                        Icon(
                            HugeIcons.Add01,
                            contentDescription = stringResource(R.string.metadata_tree_add_child),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = { onDelete(parentPath, key) },
                    ) {
                        Icon(
                            HugeIcons.Delete01,
                            contentDescription = stringResource(R.string.delete),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            MetadataRows(
                entries = childMap,
                parentPath = currentPath,
                depth = depth + 1,
                readOnly = readOnly,
                onAddChild = onAddChild,
                onEdit = onEdit,
                onDelete = onDelete,
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !readOnly) {
                        onEdit(parentPath, key, value, entries.keys)
                    }
                    .padding(start = (12 + depth * 16).dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = previewMetadataValue(value),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!readOnly) {
                    IconButton(onClick = { onEdit(parentPath, key, value, entries.keys) }) {
                        Icon(
                            HugeIcons.PencilEdit01,
                            contentDescription = stringResource(R.string.metadata_tree_edit_field),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = { onDelete(parentPath, key) }) {
                        Icon(
                            HugeIcons.Delete01,
                            contentDescription = stringResource(R.string.delete),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataFieldDialog(
    request: MetadataEditRequest,
    onDismiss: () -> Unit,
    onConfirm: (String, Any?) -> Unit,
) {
    var key by remember(request) { mutableStateOf(request.editingKey.orEmpty()) }
    var kind by remember(request) { mutableStateOf(kindOf(request.initialValue)) }
    var text by remember(request) {
        mutableStateOf(
            when (kind) {
                MetadataValueKind.LIST -> metadataValueToJson(request.initialValue).toString()
                MetadataValueKind.OBJECT -> ""
                else -> request.initialValue?.toString().orEmpty()
            }
        )
    }
    var boolValue by remember(request) { mutableStateOf(request.initialValue as? Boolean ?: false) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    val invalidKeyMessage = stringResource(R.string.metadata_tree_invalid_key)
    val keyExistsMessage = stringResource(R.string.metadata_tree_key_exists)
    val invalidNumberMessage = stringResource(R.string.metadata_tree_invalid_number)
    val invalidJsonMessage = stringResource(R.string.metadata_tree_invalid_json)

    ReadingDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (request.editingKey == null) {
                        R.string.metadata_tree_add_field
                    } else {
                        R.string.metadata_tree_edit_field
                    }
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = key,
                    onValueChange = {
                        key = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.metadata_tree_key)) },
                    singleLine = true,
                    isError = error != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MetadataKindChip(
                        selected = kind == MetadataValueKind.STRING,
                        label = stringResource(R.string.metadata_tree_type_string),
                        onClick = { kind = MetadataValueKind.STRING; error = null },
                    )
                    MetadataKindChip(
                        selected = kind == MetadataValueKind.NUMBER,
                        label = stringResource(R.string.metadata_tree_type_number),
                        onClick = { kind = MetadataValueKind.NUMBER; error = null },
                    )
                    MetadataKindChip(
                        selected = kind == MetadataValueKind.BOOLEAN,
                        label = stringResource(R.string.metadata_tree_type_boolean),
                        onClick = { kind = MetadataValueKind.BOOLEAN; error = null },
                    )
                    MetadataKindChip(
                        selected = kind == MetadataValueKind.OBJECT,
                        label = stringResource(R.string.metadata_tree_type_object),
                        onClick = { kind = MetadataValueKind.OBJECT; error = null },
                    )
                    MetadataKindChip(
                        selected = kind == MetadataValueKind.LIST,
                        label = stringResource(R.string.metadata_tree_type_list),
                        onClick = { kind = MetadataValueKind.LIST; error = null },
                    )
                }
                when (kind) {
                    MetadataValueKind.BOOLEAN -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Switch(
                                checked = boolValue,
                                onCheckedChange = { boolValue = it },
                            )
                            Text(
                                boolValue.toString(),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    MetadataValueKind.OBJECT -> {
                        Text(
                            text = stringResource(R.string.metadata_tree_object, 0),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    MetadataValueKind.LIST -> {
                        OutlinedTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.metadata_tree_value)) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    else -> {
                        OutlinedTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.metadata_tree_value)) },
                            textStyle = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmedKey = key.trim()
                val validation = when {
                    trimmedKey.isEmpty() -> invalidKeyMessage
                    trimmedKey != request.editingKey && trimmedKey in request.siblingKeys -> keyExistsMessage
                    kind == MetadataValueKind.NUMBER &&
                        text.trim().let { it.toLongOrNull() == null && it.toDoubleOrNull()?.isFinite() != true } ->
                        invalidNumberMessage
                    else -> null
                }
                if (validation != null) {
                    error = validation
                    return@TextButton
                }
                val value: Any? = when (kind) {
                    MetadataValueKind.STRING -> text
                    MetadataValueKind.NUMBER -> {
                        val trimmed = text.trim()
                        trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull()
                    }
                    MetadataValueKind.BOOLEAN -> boolValue
                    MetadataValueKind.OBJECT -> (request.initialValue as? Map<*, *>)?.let {
                        normalizeMetadataMap(it)
                    } ?: emptyMap<String, Any?>()
                    MetadataValueKind.LIST -> {
                        val parsed = runCatching {
                            Json.parseToJsonElement(text.trim().ifBlank { "[]" })
                        }.getOrNull()
                        if (parsed !is JsonArray) {
                            error = invalidJsonMessage
                            return@TextButton
                        }
                        jsonElementToMetadataValue(parsed)
                    }
                }
                onConfirm(trimmedKey, value)
            }) {
                Text(stringResource(R.string.skill_detail_page_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun MetadataKindChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
    )
}

private fun kindOf(value: Any?): MetadataValueKind = when (value) {
    is Map<*, *> -> MetadataValueKind.OBJECT
    is List<*> -> MetadataValueKind.LIST
    is Boolean -> MetadataValueKind.BOOLEAN
    is Number -> MetadataValueKind.NUMBER
    else -> MetadataValueKind.STRING
}

private fun previewMetadataValue(value: Any?): String = when (value) {
    null -> "null"
    is String -> value
    is Number, is Boolean -> value.toString()
    is List<*> -> metadataValueToJson(value).toString()
    else -> value.toString()
}.let { if (it.length > 160) it.take(157) + "..." else it }

private fun metadataValueToJson(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is Map<*, *> -> JsonObject(
        value.entries.associate { (k, v) -> k.toString() to metadataValueToJson(v) }
    )
    is Iterable<*> -> JsonArray(value.map(::metadataValueToJson))
    else -> JsonPrimitive(value.toString())
}

private fun jsonElementToMetadataValue(element: JsonElement): Any? = when (element) {
    is JsonNull -> null
    is JsonObject -> element.mapValues { jsonElementToMetadataValue(it.value) }
    is JsonArray -> element.map(::jsonElementToMetadataValue)
    is JsonPrimitive -> when {
        element.isString -> element.content
        element.booleanOrNull != null -> element.booleanOrNull
        element.longOrNull != null -> element.longOrNull
        element.doubleOrNull != null -> element.doubleOrNull
        else -> element.content
    }
}

private fun getMapAtPath(root: Map<String, Any?>, path: List<String>): Map<String, Any?> {
    if (path.isEmpty()) return root
    val child = (root[path.first()] as? Map<*, *>)?.let(::normalizeMetadataMap).orEmpty()
    return getMapAtPath(child, path.drop(1))
}

private fun updateMapAtPath(
    root: Map<String, Any?>,
    path: List<String>,
    transform: (Map<String, Any?>) -> Map<String, Any?>,
): Map<String, Any?> {
    if (path.isEmpty()) return transform(root)
    val head = path.first()
    val child = (root[head] as? Map<*, *>)?.let(::normalizeMetadataMap).orEmpty()
    return root + (head to updateMapAtPath(child, path.drop(1), transform))
}
