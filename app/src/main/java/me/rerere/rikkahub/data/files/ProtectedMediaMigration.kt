package me.rerere.rikkahub.data.files

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.MessageNodeDAO
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.utils.JsonInstant

/**
 * 把旧版本存在 upload/ 里的用户头像、角色头像/背景与角色卡图片迁移到 protected_media/。
 * 迁移后更新 Settings 与消息节点中的 URL，并移除 upload 里的旧副本与托管记录。
 */
class ProtectedMediaMigration(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val filesManager: FilesManager,
    private val messageNodeDAO: MessageNodeDAO,
) {
    suspend fun run() = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val markerDone = prefs.getBoolean(KEY_DONE, false)
        val settings = settingsStore.awaitLoaded()
        val mapping = linkedMapOf<String, String>()
        val failedCopies = mutableSetOf<String>()

        fun migrateUrl(oldUrl: String) {
            if (oldUrl in mapping) return
            val file = filesManager.resolveUploadFile(oldUrl)?.takeIf { it.isFile } ?: return
            val newUri = filesManager.createProtectedFileCopy(file.toUri(), displayName = file.name)
            if (newUri == null) {
                failedCopies += oldUrl
            } else {
                mapping[oldUrl] = newUri.toString()
            }
        }

        collectLegacyUrls(settings).forEach(::migrateUrl)

        // 读取失败时直接抛出，让启动流程下次重试，绝不把未完成的迁移标记为 done。
        val nodes = messageNodeDAO.getAllNodes()
        if (!markerDone) {
            nodes.forEach { node ->
                if (!node.messages.contains(CARD_IMAGE_KEY)) return@forEach
                val messages = runCatching {
                    JsonInstant.decodeFromString<List<UIMessage>>(node.messages)
                }.getOrNull() ?: return@forEach
                messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Image>()
                    .filter { it.metadata?.containsKey(CARD_IMAGE_KEY) == true }
                    .forEach { part -> migrateUrl(part.url) }
            }
        }

        var nodeRewriteFailed = false
        if (mapping.isNotEmpty()) {
            nodes.forEach { node ->
                val hasCandidate = mapping.keys.any { old -> node.messages.contains(old) }
                if (!hasCandidate) return@forEach
                val rewritten = runCatching {
                    remapProtectedMediaJson(node.messages, mapping)
                }.getOrNull()
                if (rewritten == null) {
                    nodeRewriteFailed = true
                } else if (rewritten != node.messages) {
                    nodeRewriteFailed = runCatching {
                        messageNodeDAO.updateMessages(node.id, rewritten)
                    }.isFailure || nodeRewriteFailed
                }
            }
            settingsStore.update { latest -> remapSettings(latest, mapping) }
            if (!nodeRewriteFailed) {
                mapping.keys.forEach { old ->
                    runCatching { filesManager.deleteChatFiles(listOf(Uri.parse(old))) }
                }
            }
        }
        if (!markerDone && failedCopies.isEmpty() && !nodeRewriteFailed) {
            prefs.edit().putBoolean(KEY_DONE, true).apply()
        }
    }

    private fun collectLegacyUrls(settings: Settings): Set<String> {
        val urls = linkedSetOf<String>()
        fun addAvatar(avatar: Avatar) {
            (avatar as? Avatar.Image)?.url?.takeIf { it.isNotBlank() }?.let(urls::add)
        }
        addAvatar(settings.displaySetting.userAvatar)
        settings.assistants.forEach { assistant ->
            addAvatar(assistant.avatar)
            assistant.background?.takeIf { it.isNotBlank() }?.let(urls::add)
            urls.addAll(assistant.imageAssets.values)
            assistant.presetMessages.forEach { message ->
                message.parts.forEach { part ->
                    if (part is UIMessagePart.Image && part.url.isNotBlank()) urls.add(part.url)
                }
            }
        }
        return urls
    }

    private fun remapSettings(settings: Settings, mapping: Map<String, String>): Settings {
        fun remapAvatar(avatar: Avatar): Avatar =
            (avatar as? Avatar.Image)?.let { image ->
                mapping[image.url]?.let { Avatar.Image(it) } ?: avatar
            } ?: avatar
        return settings.copy(
            displaySetting = settings.displaySetting.copy(
                userAvatar = remapAvatar(settings.displaySetting.userAvatar),
            ),
            assistants = settings.assistants.map { assistant ->
                assistant.copy(
                    avatar = remapAvatar(assistant.avatar),
                    background = assistant.background?.let { mapping[it] ?: it },
                    imageAssets = assistant.imageAssets.mapValues { (_, value) -> mapping[value] ?: value },
                    presetMessages = assistant.presetMessages.map { message ->
                        message.copy(
                            parts = message.parts.map { part ->
                                if (part is UIMessagePart.Image) {
                                    mapping[part.url]?.let { part.copy(url = it) } ?: part
                                } else {
                                    part
                                }
                            }
                        )
                    },
                )
            },
        )
    }

    private companion object {
        const val PREFS_NAME = "protected_media_migration"
        const val KEY_DONE = "v1_done"
        const val CARD_IMAGE_KEY = "cardImageName"
    }
}

/**
 * 仅重写 UIMessagePart.Image.url，避免字符串替换误伤其它 JSON 字段或子串 URL。
 * JSON 无法解析时抛错；没有可重写内容时原样返回。
 */
internal fun remapProtectedMediaJson(
    messagesJson: String,
    mapping: Map<String, String>,
): String {
    if (mapping.isEmpty()) return messagesJson
    if (mapping.keys.none { old -> messagesJson.contains(old) }) return messagesJson
    val messages = JsonInstant.decodeFromString<List<UIMessage>>(messagesJson)
    var changed = false
    val remapped = messages.map { message ->
        val parts = message.parts.map { part ->
            if (part is UIMessagePart.Image) {
                mapping[part.url]?.let { next ->
                    changed = true
                    part.copy(url = next)
                } ?: part
            } else {
                part
            }
        }
        if (parts == message.parts) message else message.copy(parts = parts)
    }
    return if (changed) JsonInstant.encodeToString(remapped) else messagesJson
}

/** 汇总设置中仍被头像、背景、角色卡图片资源或预设消息引用的受保护媒体 URL。 */
internal fun protectedMediaReferencedBySettings(settings: Settings): Set<String> {
    val urls = linkedSetOf<String>()
    fun addAvatar(avatar: Avatar) {
        (avatar as? Avatar.Image)?.url?.takeIf { it.isNotBlank() }?.let(urls::add)
    }
    addAvatar(settings.displaySetting.userAvatar)
    settings.assistants.forEach { assistant ->
        addAvatar(assistant.avatar)
        assistant.background?.takeIf { it.isNotBlank() }?.let(urls::add)
        assistant.imageAssets.values
            .filter { it.isNotBlank() }
            .forEach(urls::add)
        assistant.presetMessages.forEach { message ->
            message.parts.forEach { part ->
                if (part is UIMessagePart.Image && part.url.isNotBlank()) urls.add(part.url)
            }
        }
    }
    return urls
}
