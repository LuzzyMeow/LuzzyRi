package me.rerere.rikkahub.ui.pages.assistant.detail

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.uiscript.UiScriptImporter
import me.rerere.rikkahub.ui.components.message.cardImageNameMetadata
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.utils.matchingCharacterCardAssetName
import me.rerere.rikkahub.utils.resolveCardImageAsset
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.withLockedMemoryMode
import me.rerere.rikkahub.data.model.withRpCardDefaults
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.PngCharacterCardReader
import me.rerere.rikkahub.utils.JsonCharacterCardReader
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import java.util.Base64
import kotlin.uuid.Uuid

@Composable
fun AssistantImporter(
    modifier: Modifier = Modifier,
    onImport: (AssistantImportBatch, (Result<Unit>) -> Unit) -> Unit,
    onImported: () -> Unit,
) {
    var pendingItems by remember { mutableStateOf<List<PendingAssistantImport>>(emptyList()) }
    var pendingFailures by remember { mutableStateOf<List<AssistantImportFailure>>(emptyList()) }
    var isParsing by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val filesManager: FilesManager = koinInject()
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    BatchMemoryChoiceDialog(
        show = pendingItems.isNotEmpty(),
        items = pendingItems,
        failures = pendingFailures,
        importing = isImporting,
        onSelectMode = { itemId, mode ->
            if (!isImporting) {
                pendingItems = pendingItems.map { item ->
                    if (item.id == itemId) item.copy(memoryMode = mode) else item
                }
            }
        },
        onConfirm = {
            if (isImporting) return@BatchMemoryChoiceDialog
            val batch = pendingItems.toConfirmedImportBatch() ?: return@BatchMemoryChoiceDialog
            isImporting = true
            onImport(batch) { result ->
                isImporting = false
                if (result.isSuccess) {
                    pendingItems = emptyList()
                    pendingFailures = emptyList()
                    onImported()
                } else {
                    val reason = result.exceptionOrNull()?.message
                        ?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.assistant_importer_import_failed)
                    toaster.show(
                        message = context.getString(R.string.luzzyri_v250_import_save_failed, reason),
                        type = ToastType.Error,
                    )
                }
            }
        },
        onDismiss = {
            if (!isImporting) {
                pendingItems = emptyList()
                pendingFailures = emptyList()
            }
        },
    )

    val isBusy = isParsing || isImporting
    fun handleUris(uris: List<Uri>) {
        if (uris.isEmpty() || isBusy) return
        isParsing = true
        scope.launch {
            try {
                val parsedItems = mutableListOf<PendingAssistantImport>()
                val failures = mutableListOf<AssistantImportFailure>()
                for (uri in uris) {
                    val fallbackName = uri.lastPathSegment
                        ?.substringAfterLast('/')
                        ?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.luzzyri_v250_import_file_unknown)
                    var fileName = fallbackName
                    try {
                        fileName = withContext(Dispatchers.IO) {
                            runCatching { filesManager.getFileNameFromUri(uri) }.getOrNull()
                        }?.takeIf { it.isNotBlank() } ?: fallbackName
                        val parsed = withContext(Dispatchers.IO) {
                            parseAssistantFromUri(
                                context = context,
                                uri = uri,
                                filesManager = filesManager,
                            )
                        }
                        parsedItems += PendingAssistantImport(
                            result = parsed.result,
                            importedRoleCard = parsed.importedRoleCard,
                            source = parsed.source,
                            fileName = fileName,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += AssistantImportFailure(
                            fileName = fileName,
                            reason = e.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.assistant_importer_import_failed),
                        )
                    }
                }
                if (parsedItems.isNotEmpty()) {
                    pendingItems = parsedItems
                    pendingFailures = failures
                } else {
                    pendingItems = emptyList()
                    pendingFailures = emptyList()
                    if (failures.isNotEmpty()) {
                        val details = failures.joinToString("\n") {
                            context.getString(
                                R.string.luzzyri_v250_import_failure_line,
                                it.fileName,
                                it.reason,
                            )
                        }
                        val message = if (failures.size == 1) {
                            context.getString(R.string.luzzyri_v250_import_save_failed, details)
                        } else {
                            context.getString(
                                R.string.luzzyri_v250_import_all_failed_toast,
                                failures.size,
                                details,
                            )
                        }
                        toaster.show(message = message, type = ToastType.Error)
                    }
                }
            } finally {
                isParsing = false
            }
        }
    }

    val cardPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> handleUris(uris) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        OutlinedButton(
            onClick = {
                cardPickerLauncher.launch(
                    arrayOf(
                        "application/json",
                        "text/json",
                        "text/plain",
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/octet-stream",
                        "image/jpeg",
                        "image/jpg",
                        "image/png",
                    )
                )
            },
            enabled = !isBusy
        ) {
            Text(
                text = if (isParsing) {
                    stringResource(R.string.assistant_importer_importing)
                } else {
                    stringResource(R.string.assistant_importer_import_cards)
                }
            )
        }
    }
}

internal data class ParsedImport(
    val result: ImportResult,
    val importedRoleCard: Boolean,
    val source: AssistantImportSource,
)

internal data class ImportResult(
    val assistant: Assistant,
    val lorebooks: List<Lorebook>,
    val uiScript: UiScript? = null,
)

internal enum class AssistantImportSource {
    PNG_CARD,
    CHARX,
    PLAIN_IMAGE,
    JSON_CARD,
}

internal data class PendingAssistantImport(
    val id: Uuid = Uuid.random(),
    val result: ImportResult,
    val importedRoleCard: Boolean,
    val source: AssistantImportSource,
    val fileName: String? = null,
    val memoryMode: AssistantMemoryMode? = null,
) {
    fun configuredAssistant(): Assistant? {
        val mode = memoryMode ?: return null
        val requested = result.assistant.copy(memoryMode = mode, memoryModeChosen = true)
        val locked = result.assistant.withLockedMemoryMode(requested)
        return if (importedRoleCard && locked.memoryMode == AssistantMemoryMode.RP) {
            locked.withRpCardDefaults()
        } else {
            locked.copy(useGlobalMemory = false)
        }
    }
}

internal data class AssistantImportFailure(
    val fileName: String,
    val reason: String,
)

data class AssistantImportBatch(
    val assistants: List<Assistant>,
    val lorebooks: List<Lorebook> = emptyList(),
    val uiScripts: List<UiScript> = emptyList(),
)

internal fun List<PendingAssistantImport>.toConfirmedImportBatch(): AssistantImportBatch? {
    if (isEmpty() || any { it.memoryMode == null }) return null
    return AssistantImportBatch(
        assistants = mapNotNull { it.configuredAssistant() },
        lorebooks = flatMap { it.result.lorebooks }.distinctBy { it.id },
        uiScripts = mapNotNull { it.result.uiScript }.distinctBy { it.id },
    )
}

internal fun Settings.withImportBatch(batch: AssistantImportBatch): Settings {
    if (batch.assistants.isEmpty() && batch.lorebooks.isEmpty() && batch.uiScripts.isEmpty()) return this
    val existingAssistantIds = assistants.mapTo(HashSet()) { it.id }
    val usedAssistantIds = existingAssistantIds.toMutableSet()
    val newAssistants = batch.assistants.mapNotNull { imported ->
        when {
            imported.id in existingAssistantIds -> null
            usedAssistantIds.add(imported.id) -> imported
            else -> {
                var newId = Uuid.random()
                while (!usedAssistantIds.add(newId)) {
                    newId = Uuid.random()
                }
                imported.copy(id = newId)
            }
        }
    }
    val existingLorebookIds = lorebooks.mapTo(HashSet()) { it.id }
    val existingScriptIds = uiScripts.mapTo(HashSet()) { it.id }
    return copy(
        assistants = assistants + newAssistants,
        lorebooks = lorebooks + batch.lorebooks.filter { existingLorebookIds.add(it.id) },
        uiScripts = uiScripts + batch.uiScripts.filter { existingScriptIds.add(it.id) },
    )
}

private suspend fun parseAssistantFromUri(
    context: Context,
    uri: Uri,
    filesManager: FilesManager,
): ParsedImport {
    val mime = withContext(Dispatchers.IO) { filesManager.getFileMimeType(uri) }
    // CharX 的 mime 不可信：zip 形态是 application/octet-stream，普通照片也是 image/jpeg，只能看包里有没有 card.json
    val isCharxCandidate = mime != "image/png" && mime != "application/json" &&
        mime != "text/json" && mime != "text/plain"
    if (isCharxCandidate) {
        parseCharx(context, uri, filesManager)?.let { return it }
        if (mime != null && mime.startsWith("image/")) {
            return parsePlainImage(context, uri, filesManager)
        }
    }
    if ((mime == "application/octet-stream" || mime == null) && isJsonCardUri(context, uri, filesManager)) {
        return parseJsonCard(context, uri)
    }
    if (mime == "image/png") {
        return parsePngCard(context, uri, filesManager)
    }
    if (mime == "application/json" || mime == "text/json" || mime == "text/plain") {
        return parseJsonCard(context, uri)
    }
    error(context.getString(R.string.assistant_importer_unsupported_file_type, mime ?: "unknown"))
}

private suspend fun isJsonCardUri(context: Context, uri: Uri, filesManager: FilesManager): Boolean =
    withContext(Dispatchers.IO) {
        val fileName = filesManager.getFileNameFromUri(uri)
        if (fileName?.substringAfterLast('.', "")?.equals("json", ignoreCase = true) == true) {
            return@withContext true
        }
        val prefix = context.contentResolver.openInputStream(uri)?.use { input ->
            ByteArray(4096).let { buffer ->
                var length = 0
                while (length < buffer.size) {
                    val count = input.read(buffer, length, buffer.size - length)
                    if (count <= 0) break
                    length += count
                }
                buffer.copyOf(length)
            }
        } ?: return@withContext false
        prefix.looksLikeJsonCard()
    }

internal fun ByteArray.looksLikeJsonCard(): Boolean {
    var index = 0
    if (size >= 3 && this[0] == 0xEF.toByte() && this[1] == 0xBB.toByte() && this[2] == 0xBF.toByte()) {
        index = 3
    }
    while (index < size && this[index].toInt().toChar().isWhitespace()) index++
    return index < size && this[index] == '{'.code.toByte()
}

private suspend fun parseJsonCard(
    context: Context,
    uri: Uri,
): ParsedImport = withContext(Dispatchers.IO) {
    try {
        val json = context.contentResolver.openInputStream(uri)?.use {
            JsonCharacterCardReader.readCardJson(it)
        } ?: error(context.getString(R.string.assistant_importer_read_json_failed))
        val root = Json.parseToJsonElement(json).jsonObject
        ParsedImport(
            result = parseAssistant(context, root, background = null, imageAssets = emptyMap()),
            importedRoleCard = true,
            source = AssistantImportSource.JSON_CARD,
        )
    } catch (e: JsonCharacterCardReader.ValidationException) {
        when (e.error) {
            JsonCharacterCardReader.Error.TooLarge -> error(context.getString(R.string.assistant_importer_read_json_failed))
            JsonCharacterCardReader.Error.InvalidJson -> error(context.getString(R.string.assistant_importer_read_json_failed))
            JsonCharacterCardReader.Error.NotObject -> error(context.getString(R.string.assistant_importer_read_json_failed))
            JsonCharacterCardReader.Error.TooDeep -> error(context.getString(R.string.assistant_importer_read_json_failed))
            JsonCharacterCardReader.Error.MissingSpec -> error(context.getString(R.string.assistant_importer_unsupported_spec))
            JsonCharacterCardReader.Error.UnsupportedSpec -> error(context.getString(R.string.assistant_importer_unsupported_spec, e.detail))
        }
    }
}

private suspend fun parsePngCard(
    context: Context,
    uri: Uri,
    filesManager: FilesManager,
): ParsedImport = withContext(Dispatchers.IO) {
    val card = PngCharacterCardReader.readCard(context, uri)
    val copied = filesManager.createProtectedFileCopy(uri, displayName = "card.png")?.toString()
    val root = Json.parseToJsonElement(card.json).jsonObject
    val assets = saveCardImageAssets(root, card.textChunks, filesManager)
    ParsedImport(
        result = parseAssistant(context, root, copied, assets),
        importedRoleCard = true,
        source = AssistantImportSource.PNG_CARD,
    )
}

/** 不带 card.json 的普通图片按普通角色导入：图片即头像 */
private suspend fun parsePlainImage(
    context: Context,
    uri: Uri,
    filesManager: FilesManager,
): ParsedImport {
    val (avatar, name) = withContext(Dispatchers.IO) {
        val copied = filesManager.createProtectedFileCopy(uri, displayName = "card.png")?.toString()
        val fileName = filesManager.getFileNameFromUri(uri)?.substringBeforeLast('.').orEmpty()
        copied to fileName.ifBlank { "Character" }
    }
    if (avatar == null) {
        error(context.getString(R.string.assistant_importer_import_failed))
    }
    return ParsedImport(
        result = ImportResult(
            assistant = Assistant(
                name = name,
                avatar = Avatar.Image(avatar),
                background = avatar,
            ),
            lorebooks = emptyList(),
        ),
        importedRoleCard = false,
        source = AssistantImportSource.PLAIN_IMAGE,
    )
}

/** 返回 null 表示这个文件不是 CharX，调用方继续按 mime 走普通导入 */
private suspend fun parseCharx(
    context: Context,
    uri: Uri,
    filesManager: FilesManager,
): ParsedImport? {
    val imported = UiScriptImporter.importCharx(context, uri, filesManager) ?: return null
    val root = Json.parseToJsonElement(imported.cardJson).jsonObject
    val result = parseAssistant(
        context = context,
        root = root,
        background = imported.avatarUri,
        imageAssets = imported.imageAssets,
    )
    // card.json 的 character_book 与 module.risum 的 lorebook 是同一份内容，优先用前者，避免导入出两本重复世界书
    val lorebooks = if (result.lorebooks.isNotEmpty()) {
        result.lorebooks
    } else {
        imported.lorebook?.let { listOf(it) } ?: emptyList()
    }
    val script = imported.uiScript
    val assistant = result.assistant.copy(
        lorebookIds = result.assistant.lorebookIds + lorebooks.map { it.id },
        uiScriptIds = script?.let { result.assistant.uiScriptIds + it.id } ?: result.assistant.uiScriptIds,
    )
    val bound = result.copy(assistant = assistant, lorebooks = lorebooks, uiScript = script)
    return ParsedImport(
        result = bound,
        importedRoleCard = true,
        source = AssistantImportSource.CHARX,
    )
}

private fun parseAssistant(
    context: Context?,
    root: JsonObject,
    background: String?,
    imageAssets: Map<String, String>,
): ImportResult {
    val data = root["data"]?.jsonObject ?: root
    val name = data.text("name")
        ?: error(context?.getString(R.string.assistant_importer_missing_name_field) ?: "missing_name_field")
    val description = data.text("description")
    val firstMessage = data.text("first_mes")
    val system = data.text("system_prompt")
    val personality = data.text("personality")
    val scenario = data.text("scenario")
    val exampleDialogue = data.text("mes_example")
    val postHistory = data.text("post_history_instructions")

    val prompt = buildString {
        appendLine("You are roleplaying as $name.")
        appendLine()
        if (!system.isNullOrBlank()) {
            appendLine(system)
            appendLine()
        }
        appendLine("## Description of the character")
        appendLine(description ?: "Empty")
        appendLine()
        appendLine("## Personality of the character")
        appendLine(personality ?: "Empty")
        appendLine()
        appendLine("## Scenario")
        appendLine(scenario ?: "Empty")
        if (!exampleDialogue.isNullOrBlank()) {
            appendLine()
            appendLine("## Example dialogue")
            appendLine(exampleDialogue)
        }
        if (!postHistory.isNullOrBlank()) {
            appendLine()
            appendLine("## Post-history instructions")
            appendLine(postHistory)
        }
    }

    val lorebooks = parseLorebooks(data, name)
    val assistant = Assistant(
        name = name,
        avatar = background?.let { Avatar.Image(it) } ?: Avatar.Dummy,
        backgroundOpacity = 0.7f,
        systemPrompt = prompt,
        presetMessages = buildPresetMessages(firstMessage, imageAssets, background),
        background = background,
        imageAssets = imageAssets,
        lorebookIds = lorebooks.mapTo(linkedSetOf()) { it.id },
    )
    return ImportResult(assistant = assistant, lorebooks = lorebooks)
}

internal fun parseAssistantFromCardJson(
    context: Context? = null,
    root: JsonObject,
): ImportResult {
    return parseAssistant(
        context = context,
        root = root,
        background = null,
        imageAssets = emptyMap(),
    )
}

private val CARD_IMAGE_PLACEHOLDER = Regex("""<img\s*=\s*"([^"]+)"\s*/?>""", RegexOption.IGNORE_CASE)

private fun buildPresetMessages(
    text: String?,
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): List<UIMessage> {
    if (text.isNullOrBlank()) return emptyList()

    val parts = buildList {
        var cursor = 0
        CARD_IMAGE_PLACEHOLDER.findAll(text).forEach { match ->
            val before = text.substring(cursor, match.range.first)
            if (before.isNotBlank()) add(UIMessagePart.Text(before))
            val name = match.groupValues[1]
            val url = resolveCardImageAsset(imageAssets, name) ?: fallbackImage
            if (url != null) {
                add(UIMessagePart.Image(url, cardImageNameMetadata(name)))
            } else {
                add(UIMessagePart.Text(match.value))
            }
            cursor = match.range.last + 1
        }
        val tail = text.substring(cursor)
        if (tail.isNotBlank()) add(UIMessagePart.Text(tail))
    }

    return if (parts.isEmpty()) emptyList() else {
        listOf(UIMessage(role = MessageRole.ASSISTANT, parts = parts))
    }
}

private fun saveCardImageAssets(
    root: JsonObject,
    chunks: Map<String, String>,
    filesManager: FilesManager,
): Map<String, String> {
    val data = root["data"]?.jsonObject ?: root
    val references = mutableSetOf<String>()
    collectImageReferences(data, references)
    if (references.isEmpty()) return emptyMap()

    val assets = data["assets"]?.jsonArray ?: return emptyMap()
    val result = linkedMapOf<String, String>()
    assets.mapNotNull { it as? JsonObject }.forEach { asset ->
        val assetName = asset.text("name") ?: return@forEach
        val name = matchingCharacterCardAssetName(references, assetName) ?: return@forEach
        val uri = asset.text("uri") ?: return@forEach
        val ext = asset.text("ext")?.takeIf { it.isNotBlank() } ?: "webp"
        val index = uri.substringAfter("__asset:", "").takeIf { it.isNotBlank() } ?: return@forEach
        val encoded = chunks["chara-ext-asset_:$index"] ?: return@forEach
        val bytes = decodeAsset(encoded) ?: return@forEach
        val saved = filesManager.createProtectedFilesByByteArrays(
            byteArrays = listOf(bytes),
            displayName = "$name.$ext",
            mimeType = "image/$ext",
        ).firstOrNull()?.toString() ?: return@forEach
        result[name] = saved
    }
    return result
}

private fun collectImageReferences(element: JsonElement, output: MutableSet<String>) {
    when (element) {
        is JsonObject -> element.values.forEach { collectImageReferences(it, output) }
        is JsonArray -> element.forEach { collectImageReferences(it, output) }
        is JsonPrimitive -> if (element.isString) {
            CARD_IMAGE_PLACEHOLDER.findAll(element.content).forEach { output += it.groupValues[1] }
        }
    }
}

private fun decodeAsset(value: String): ByteArray? {
    val encoded = value.trim()
        .substringAfter("base64,", value.trim())
        .filterNot { it.isWhitespace() }
    if (encoded.isEmpty()) return null
    return runCatching {
        Base64.getDecoder().decode(encoded)
    }.getOrNull()
}

internal fun parseLorebooks(data: JsonObject, assistantName: String): List<Lorebook> {
    val book = data["character_book"]?.jsonObject ?: return emptyList()
    val entries = when (val rawEntries = book["entries"]) {
        is JsonArray -> rawEntries.mapNotNull { it as? JsonObject }
        is JsonObject -> rawEntries.values.mapNotNull { it as? JsonObject }
        else -> emptyList()
    }.mapIndexedNotNull { index, entry ->
        parseLorebookEntry(entry, index)
    }
    if (entries.isEmpty()) return emptyList()

    val bookName = book.text("name")?.takeIf { it.isNotBlank() } ?: "$assistantName 世界书"
    return listOf(
        Lorebook(
            id = Uuid.random(),
            name = bookName,
            description = book.text("description").orEmpty(),
            enabled = true,
            entries = entries,
        )
    )
}

private fun parseLorebookEntry(entry: JsonObject, index: Int): PromptInjection.RegexInjection? {
    val content = entry.text("content")?.takeIf { it.isNotBlank() } ?: return null
    val keys = entry.stringList("keys") + entry.stringList("key")
    val enabled = (entry.boolean("enabled") ?: true) && !(entry.boolean("disable") ?: false)
    val extension = entry["extensions"] as? JsonObject
    val name = entry.text("comment")?.takeIf { it.isNotBlank() }
        ?: entry.text("name")?.takeIf { it.isNotBlank() }
        ?: keys.firstOrNull()
        ?: "Entry ${index + 1}"

    return PromptInjection.RegexInjection(
        id = Uuid.random(),
        name = name,
        enabled = enabled,
        priority = entry.int("insertion_order") ?: entry.int("order") ?: 100,
        position = mapPosition(entry["position"] ?: extension?.get("position")),
        content = content,
        injectDepth = entry.int("depth") ?: 4,
        role = MessageRole.SYSTEM,
        keywords = keys,
        useRegex = false,
        caseSensitive = entry.boolean("case_sensitive") ?: entry.boolean("caseSensitive") ?: false,
        scanDepth = entry.int("scan_depth") ?: entry.int("scanDepth") ?: 4,
        constantActive = entry.boolean("constant") ?: false,
    )
}

private fun mapPosition(value: JsonElement?): InjectionPosition {
    val text = (value as? JsonPrimitive)?.contentOrNull
    return when {
        text?.toIntOrNull() == 0 -> InjectionPosition.BEFORE_SYSTEM_PROMPT
        text?.toIntOrNull() == 1 -> InjectionPosition.AFTER_SYSTEM_PROMPT
        text?.toIntOrNull() == 2 || text?.toIntOrNull() == 3 -> InjectionPosition.TOP_OF_CHAT
        text?.toIntOrNull() == 4 -> InjectionPosition.AT_DEPTH
        text?.contains("before", ignoreCase = true) == true -> InjectionPosition.BEFORE_SYSTEM_PROMPT
        text?.contains("after", ignoreCase = true) == true -> InjectionPosition.AFTER_SYSTEM_PROMPT
        text?.contains("top", ignoreCase = true) == true -> InjectionPosition.TOP_OF_CHAT
        text?.contains("bottom", ignoreCase = true) == true -> InjectionPosition.BOTTOM_OF_CHAT
        text?.contains("depth", ignoreCase = true) == true -> InjectionPosition.AT_DEPTH
        else -> InjectionPosition.AFTER_SYSTEM_PROMPT
    }
}

private fun JsonObject.text(key: String): String? =
    this[key]?.jsonPrimitiveOrNull?.contentOrNull

private fun JsonObject.int(key: String): Int? =
    this[key]?.jsonPrimitiveOrNull?.intOrNull
        ?: this[key]?.jsonPrimitiveOrNull?.contentOrNull?.toIntOrNull()

private fun JsonObject.boolean(key: String): Boolean? =
    this[key]?.jsonPrimitiveOrNull?.booleanOrNull
        ?: this[key]?.jsonPrimitiveOrNull?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.stringList(key: String): List<String> {
    return when (val value = this[key]) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> listOfNotNull(value.contentOrNull)
        else -> emptyList()
    }.filter { it.isNotBlank() }
}
