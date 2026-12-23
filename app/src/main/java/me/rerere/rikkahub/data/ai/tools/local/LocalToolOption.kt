package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 默认助手的“全部工具”；新增工具时同步加到这里。 */
val ALL_LOCAL_TOOL_OPTIONS: List<LocalToolOption> = listOf(
    LocalToolOption.JavascriptEngine,
    LocalToolOption.TimeInfo,
    LocalToolOption.Clipboard,
    LocalToolOption.Tts,
    LocalToolOption.AskUser,
    LocalToolOption.ScreenTime,
    LocalToolOption.Calendar,
    LocalToolOption.Location,
    LocalToolOption.ChartDisplay,
    LocalToolOption.PhoneUse,
    LocalToolOption.RpGrep,
    LocalToolOption.RpRandom,
    LocalToolOption.AgentTeam,
    LocalToolOption.SemanticSearch,
)

/** Craft 工具默认关闭, 需要用户在工作区设置里开启并下载对应 app。 */
val CRAFT_TOOL_OPTIONS: List<LocalToolOption> = listOf(
    LocalToolOption.CraftGridCraft,
    LocalToolOption.CraftWordCraft,
    LocalToolOption.CraftPdfCraft,
    LocalToolOption.CraftDeckCraft,
    LocalToolOption.CraftPhotoCraft,
    LocalToolOption.CraftFilmCraft,
    LocalToolOption.CraftSoundCraft,
)

val FIXED_SYSTEM_TOOLS = listOf(
    LocalToolOption.AssistantManagement,
    LocalToolOption.ThemeBuild,
    LocalToolOption.Drawing,
    LocalToolOption.PresetToolManagement,
    LocalToolOption.UiScriptManagement,
    LocalToolOption.Worldbook,
)

@Serializable
sealed class LocalToolOption {
    @Serializable
    @SerialName("assistant_management")
    data object AssistantManagement : LocalToolOption()

    @Serializable
    @SerialName("theme_build")
    data object ThemeBuild : LocalToolOption()

    @Serializable
    @SerialName("drawing")
    data object Drawing : LocalToolOption()

    @Serializable
    @SerialName("preset_tool_management")
    data object PresetToolManagement : LocalToolOption()

    @Serializable
    @SerialName("ui_script_management")
    data object UiScriptManagement : LocalToolOption()

    @Serializable
    @SerialName("javascript_engine")
    data object JavascriptEngine : LocalToolOption()

    @Serializable
    @SerialName("time_info")
    data object TimeInfo : LocalToolOption()

    @Serializable
    @SerialName("clipboard")
    data object Clipboard : LocalToolOption()

    @Serializable
    @SerialName("tts")
    data object Tts : LocalToolOption()

    @Serializable
    @SerialName("ask_user")
    data object AskUser : LocalToolOption()

    @Serializable
    @SerialName("screen_time")
    data object ScreenTime : LocalToolOption()

    @Serializable
    @SerialName("calendar")
    data object Calendar : LocalToolOption()

    @Serializable
    @SerialName("location")
    data object Location : LocalToolOption()

    @Serializable
    @SerialName("chart_display")
    data object ChartDisplay : LocalToolOption()

    @Serializable
    @SerialName("phone_use")
    data object PhoneUse : LocalToolOption()

    @Serializable
    @SerialName("rp_grep")
    data object RpGrep : LocalToolOption()

    @Serializable
    @SerialName("rp_random")
    data object RpRandom : LocalToolOption()

    /** 旧的 RP 增强工具标识，仅保留反序列化兼容；归一化时直接移除。 */
    @Serializable
    @SerialName("rp_enhanced")
    data object RpEnhanced : LocalToolOption()

    @Serializable
    @SerialName("bilibili_video")
    data object BilibiliVideo : LocalToolOption()

    /**
     * 世界书知识工具：鹿溪固定开启，其他角色自行选择。
     * 合并后仅通过 assistant.lorebookIds 限定可访问的世界书知识内容。
     */
    @Serializable
    @SerialName("worldbook")
    data object Worldbook : LocalToolOption()

    /**
     * 旧知识库工具标识，仅保留反序列化兼容；目录/ALL/FIXED 中不再出现。
     * SettingsNormalization 会把旧值归一化为 [Worldbook]。
     */
    @Serializable
    @SerialName("knowledge_base")
    data object KnowledgeBase : LocalToolOption()

    @Serializable
    @SerialName("agent_team")
    data object AgentTeam : LocalToolOption()

    @Serializable
    @SerialName("semantic_search")
    data object SemanticSearch : LocalToolOption()

    @Serializable
    @SerialName("craft_gridcraft")
    data object CraftGridCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_wordcraft")
    data object CraftWordCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_pdfcraft")
    data object CraftPdfCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_deckcraft")
    data object CraftDeckCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_photocraft")
    data object CraftPhotoCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_filmcraft")
    data object CraftFilmCraft : LocalToolOption()

    @Serializable
    @SerialName("craft_soundcraft")
    data object CraftSoundCraft : LocalToolOption()
}

/** LocalToolOption 到 Craft app id 的映射, 只覆盖 Craft 项 */
fun LocalToolOption.craftAppId(): String? = when (this) {
    LocalToolOption.CraftGridCraft -> "gridcraft"
    LocalToolOption.CraftWordCraft -> "wordcraft"
    LocalToolOption.CraftPdfCraft -> "pdfcraft"
    LocalToolOption.CraftDeckCraft -> "deckcraft"
    LocalToolOption.CraftPhotoCraft -> "photocraft"
    LocalToolOption.CraftFilmCraft -> "filmcraft"
    LocalToolOption.CraftSoundCraft -> "soundcraft"
    else -> null
}
