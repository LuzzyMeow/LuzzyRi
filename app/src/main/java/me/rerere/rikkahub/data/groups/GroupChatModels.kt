package me.rerere.rikkahub.data.groups

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.uiscript.activeUiScriptsOf
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getGlobalChatModel
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.skills.normalizedSkillBindingSets
import me.rerere.rikkahub.data.model.GroupSpeakingMode
import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.datastore.findProvider
import kotlin.uuid.Uuid

/**
 * 群聊复用 Assistant 作为“角色层级”的对象（isGroup=true）：
 * - 名称、头像、背景、工具开关、MCP、skill、预设内容、工作区、共享提示词直接复用 Assistant 字段；
 * - 成员为角色 id 列表（Uuid）；成员自身的提示词/头像/UI 模板/世界书保持各自设置，不在群聊内改写；
 * - 每成员供应商/模型通过 [groupMemberProviderId] / [groupMemberModelId] 覆盖（null 跟随成员自身设置）；
 * - 群聊固定为 RP + 会话记忆模式，不启用角色级记忆库。
 */
@Serializable
data class GroupMemberRoute(
    val memberId: Uuid,
    val providerId: Uuid? = null,
    val modelId: Uuid? = null,
)

private fun UIMessage.groupMemberId(): Uuid? = parts.filterIsInstance<UIMessagePart.Text>()
    .firstOrNull { it.text.startsWith(GROUP_MEMBER_PREFIX) }
    ?.text
    ?.removePrefix(GROUP_MEMBER_PREFIX)
    ?.trim()
    ?.let { runCatching { Uuid.parse(it) }.getOrNull() }

fun Assistant.groupMemberIds(): List<Uuid> {
    val stored = groupMemberIds.distinct()
    if (stored.isNotEmpty() || !isGroup) return stored
    // 兼容 2.4.1 预发布版本：成员 ID 曾临时存放在 presetMessages 中。
    return presetMessages.mapNotNull { it.groupMemberId() }.distinct()
}

fun Assistant.migrateLegacyGroupStorage(): Assistant {
    if (!isGroup || groupMemberIds.isNotEmpty()) return this
    val legacyIds = presetMessages.mapNotNull { it.groupMemberId() }.distinct()
    if (legacyIds.isEmpty()) return this
    return copy(
        groupMemberIds = legacyIds,
        presetMessages = presetMessages.filter { it.groupMemberId() == null },
    )
}

fun Assistant.groupMemberRoutes(): List<GroupMemberRoute> {
    val ids = groupMemberIds()
    val routes = customBodies.mapNotNull { body ->
        if (!body.key.startsWith(GROUP_ROUTE_KEY_PREFIX)) return@mapNotNull null
        val raw = (body.value as? JsonPrimitive)?.content ?: return@mapNotNull null
        val match = GROUP_ROUTE_REGEX.matchEntire(raw.trim()) ?: return@mapNotNull null
        val member = runCatching { Uuid.parse(match.groupValues[1]) }.getOrNull() ?: return@mapNotNull null
        val provider = match.groupValues[2].takeIf { it.isNotBlank() }?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        val model = match.groupValues[3].takeIf { it.isNotBlank() }?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        GroupMemberRoute(member, provider, model)
    }.associateBy { it.memberId }
    return ids.map { id ->
        routes[id] ?: GroupMemberRoute(id)
    }
}

fun Assistant.withGroupMembers(memberIds: List<Uuid>): Assistant {
    val ids = memberIds.distinct()
    return copy(
        groupMemberIds = ids,
        presetMessages = presetMessages.filter { it.groupMemberId() == null },
        customBodies = customBodies.filter { body ->
            !body.key.startsWith(GROUP_ROUTE_KEY_PREFIX) ||
                ids.any { body.key == GROUP_ROUTE_KEY_PREFIX + it }
        },
    )
}

fun Assistant.withGroupMemberRoute(route: GroupMemberRoute): Assistant {
    val routes = groupMemberRoutes().toMutableList()
    val index = routes.indexOfFirst { it.memberId == route.memberId }
    if (index >= 0) routes[index] = route else routes += route
    return copy(
        customBodies = routes.map { item ->
            me.rerere.ai.provider.CustomBody(
                key = GROUP_ROUTE_KEY_PREFIX + item.memberId,
                value = JsonPrimitive(
                    "g1|${item.memberId}|${item.providerId?.toString().orEmpty()}|${item.modelId?.toString().orEmpty()}"
                ),
            )
        } + customBodies.filterNot { it.key.startsWith(GROUP_ROUTE_KEY_PREFIX) },
    )
}

fun Assistant.withEffectiveGroupMemoryMode(): Assistant = if (isGroup) {
    copy(
        memoryMode = AssistantMemoryMode.RP,
        memoryModeChosen = true,
        enableMemory = false,
        useGlobalMemory = false,
        autoConsolidateMemory = false,
    )
} else {
    this
}

/** 群聊当前参与者（按成员顺序，实际存在的角色）。 */
fun Settings.groupMembers(group: Assistant): List<Assistant> =
    group.groupMemberIds().mapNotNull { id -> assistants.firstOrNull { it.id == id } }

/** A valid model explicitly selected for this member inside the group, if one exists. */
fun Settings.groupMemberOverrideModel(route: GroupMemberRoute): Model? {
    val model = route.modelId?.let { findModelById(it) } ?: return null
    val provider = model.findProvider(providers)
    if (model.type != ModelType.CHAT || provider?.enabled != true) return null
    if (route.providerId != null && provider.id != route.providerId) return null
    return model
}

/** 群聊成员在群聊内使用的模型：成员独立覆盖优先，其次成员自身绑定，再全局默认。 */
fun Settings.groupMemberModel(route: GroupMemberRoute): Model? {
    val member = assistants.firstOrNull { it.id == route.memberId }
    groupMemberOverrideModel(route)?.let { return it }
    val memberModel = member?.chatModelId?.let { findModelById(it) }
    val memberProvider = memberModel?.findProvider(providers)
    if (memberModel?.type == ModelType.CHAT && memberProvider?.enabled == true) {
        return memberModel
    }
    val globalModel = getGlobalChatModel()
    val globalProvider = globalModel?.findProvider(providers)
    return globalModel?.takeIf {
        it.type == ModelType.CHAT && globalProvider?.enabled == true
    } ?: providers.asSequence()
        .filter { it.enabled }
        .flatMap { it.models.asSequence() }
        .firstOrNull { it.type == ModelType.CHAT }
}

/** Every current group member needs a resolved chat model before a group turn can start. */
fun Settings.groupMembersHaveChatModels(group: Assistant): Boolean {
    val members = groupMembers(group)
    return members.isNotEmpty() && members.all { member ->
        val route = group.groupMemberRoutes().firstOrNull { it.memberId == member.id } ?: GroupMemberRoute(member.id)
        groupMemberModel(route) != null
    }
}

/** 群聊成员在群聊内可用的工具集合：群级工具开关是唯一事实源，与成员单聊设置互不影响。 */
fun groupEffectiveTools(@Suppress("UNUSED_PARAMETER") group: Assistant, member: Assistant): List<LocalToolOption> =
    group.localTools.distinct()

/**
 * 群聊成员的有效角色视图：
 * - 共享提示词与群聊工作区注入；
 * - 头像、提示词、UI 模板、世界书仍取成员自身；
 * - 工具/MCP/skill/预设/工作区按群级设置覆盖；自定义请求在群聊内不可用，
 *   成员单聊时的头像、提示词、UI 模板、世界书与自定义请求不受影响。
 */
fun Settings.effectiveGroupMemberAssistant(group: Assistant, member: Assistant): Assistant {
    val route = group.groupMemberRoutes().firstOrNull { it.memberId == member.id }
    val model = route?.let { groupMemberModel(it) }
    val (boundSkills, enabledSkills) = group.normalizedSkillBindingSets()
    return member.copy(
        chatModelId = if (route == null) member.chatModelId else model?.id,
        systemPrompt = buildString {
            if (group.systemPrompt.isNotBlank()) {
                append(group.systemPrompt.trim())
                appendLine()
                appendLine()
            }
            append(member.systemPrompt)
        }.trim(),
        localTools = groupEffectiveTools(group, member),
        mcpServers = group.mcpServers,
        boundSkills = boundSkills,
        enabledSkills = enabledSkills,
        modeInjectionIds = group.modeInjectionIds,
        lorebookIds = member.lorebookIds,
        uiScriptIds = member.uiScriptIds,
        workspaceId = group.workspaceId,
        toolCallStrategy = group.toolCallStrategy,
        customHeaders = emptyList(),
        customBodies = emptyList(),
        enableMemory = false,
        useGlobalMemory = false,
        memoryMode = AssistantMemoryMode.RP,
        isBuiltIn = false,
    )
}

/**
 * 群聊内生效的 UI 脚本：合并所有成员各自绑定的 UI 模板（保持顺序并去重）。
 * 非群聊角色仍走 [activeUiScriptsOf] 的单角色规则。
 */
fun Settings.groupEffectiveUiScripts(group: Assistant): List<UiScript> {
    if (!group.isGroup) return activeUiScriptsOf(group)
    if (!uiScriptSettings.enabled) return emptyList()
    val ids = groupMembers(group).flatMapTo(linkedSetOf()) { it.uiScriptIds }
    if (ids.isEmpty()) return emptyList()
    return uiScripts.filter { it.enabled && it.id in ids }
}

const val GROUP_MEMBER_PREFIX = "luzzi-group-member:"
const val GROUP_ROUTE_KEY_PREFIX = "luzzi-group-route:"
private val GROUP_ROUTE_REGEX = Regex("^g1\\|([^|]+)\\|([^|]*)\\|([^|]*)$")
