package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import androidx.annotation.StringRes
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftManifest
import me.rerere.rikkahub.data.model.RP_DEDUP_CAPABILITY_ID
import me.rerere.rikkahub.utils.JsonInstant
import org.koin.core.context.GlobalContext

/** 前端工具设置页使用的分组；工具返回的 `category` 也由同一份资源解析。 */
enum class LocalToolCategory(@param:StringRes val titleRes: Int) {
    MEDIA(R.string.assistant_page_tool_group_media),
    CODE(R.string.assistant_page_tool_group_code),
    SYSTEM(R.string.system_tool_group),
    CRAFT(R.string.craft_section_title),
    RP(R.string.assistant_page_tool_group_rp),
}

data class LocalToolSpec(
    val option: LocalToolOption,
    @param:StringRes val titleRes: Int? = null,
    @param:StringRes val descriptionRes: Int? = null,
    val category: LocalToolCategory,
    val craftAppId: String? = null,
)

data class LocalToolDisplayInfo(
    val id: String,
    val displayName: String,
    val subtitle: String?,
    val category: String,
    val option: LocalToolOption,
) {
    fun toJson(enabled: Boolean) = buildJsonObject {
        put("id", id)
        put("key", id)
        put("display_name", displayName)
        subtitle?.takeIf { it.isNotBlank() }?.let { put("subtitle", it) }
        put("category", category)
        put("enabled", enabled)
    }
}

/**
 * 现有工具内部的能力条目，不注册为新的 [LocalToolOption]，也不进入顶层工具绑定列表。
 */
data class LocalToolCapability(
    val id: String,
    val parent: LocalToolOption,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
)

/**
 * 本地工具的展示名称/副标题/分组的唯一数据源。
 *
 * 前端设置页通过 [spec] 的 `titleRes` / `descriptionRes` 渲染 switch 行，
 * 助手管理工具通过 [displayInfo] 解析同一组资源，因此两边不会出现名称漂移。
 */
object LocalToolCatalog {
    val capabilities: List<LocalToolCapability> = listOf(
        LocalToolCapability(
            id = RP_DEDUP_CAPABILITY_ID,
            parent = LocalToolOption.RpEnhanced,
            titleRes = R.string.assistant_page_tool_rp_dedup_title,
            descriptionRes = R.string.assistant_page_tool_rp_dedup_desc,
        ),
    )

    fun capability(id: String): LocalToolCapability? = capabilities.firstOrNull { it.id == id }

    val specs: List<LocalToolSpec> = listOf(
        LocalToolSpec(
            LocalToolOption.AssistantManagement,
            R.string.system_tool_assistant,
            R.string.system_tool_assistant_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.ThemeBuild,
            R.string.system_tool_theme,
            R.string.system_tool_theme_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.Drawing,
            R.string.system_tool_drawing,
            R.string.system_tool_drawing_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.PresetToolManagement,
            R.string.system_tool_bindings,
            R.string.system_tool_bindings_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.UiScriptManagement,
            R.string.ui_script_management_title,
            R.string.ui_script_management_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.Location,
            R.string.assistant_page_local_tools_location_title,
            R.string.assistant_page_local_tools_location_desc,
            LocalToolCategory.SYSTEM,
        ),
        LocalToolSpec(
            LocalToolOption.JavascriptEngine,
            R.string.assistant_page_local_tools_javascript_engine_title,
            R.string.assistant_page_local_tools_javascript_engine_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.KnowledgeBase,
            R.string.assistant_page_local_tools_knowledge_title,
            R.string.assistant_page_local_tools_knowledge_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.AgentTeam,
            R.string.assistant_page_local_tools_agent_team_title,
            R.string.assistant_page_local_tools_agent_team_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.TimeInfo,
            R.string.assistant_page_local_tools_time_info_title,
            R.string.assistant_page_local_tools_time_info_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.Clipboard,
            R.string.assistant_page_local_tools_clipboard_title,
            R.string.assistant_page_local_tools_clipboard_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.Tts,
            R.string.assistant_page_local_tools_tts_title,
            R.string.assistant_page_local_tools_tts_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.AskUser,
            R.string.assistant_page_local_tools_ask_user_title,
            R.string.assistant_page_local_tools_ask_user_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.ScreenTime,
            R.string.assistant_page_local_tools_screen_time_title,
            R.string.assistant_page_local_tools_screen_time_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.Calendar,
            R.string.assistant_page_local_tools_calendar_title,
            R.string.assistant_page_local_tools_calendar_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.ChartDisplay,
            R.string.assistant_page_local_tools_chart_display_title,
            R.string.assistant_page_local_tools_chart_display_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.PhoneUse,
            R.string.assistant_page_local_tools_phone_use_title,
            R.string.assistant_page_local_tools_phone_use_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.BilibiliVideo,
            R.string.assistant_page_local_tools_bilibili_title,
            R.string.assistant_page_local_tools_bilibili_desc,
            LocalToolCategory.MEDIA,
        ),
        LocalToolSpec(
            LocalToolOption.RpGrep,
            R.string.assistant_page_tool_rp_grep_title,
            R.string.assistant_page_tool_rp_grep_desc,
            LocalToolCategory.RP,
        ),
        LocalToolSpec(
            LocalToolOption.RpRandom,
            R.string.assistant_page_tool_rp_random_title,
            R.string.assistant_page_tool_rp_random_desc,
            LocalToolCategory.RP,
        ),
        LocalToolSpec(
            LocalToolOption.SemanticSearch,
            R.string.assistant_page_local_tools_semantic_search_title,
            R.string.assistant_page_local_tools_semantic_search_desc,
            LocalToolCategory.CODE,
        ),
        LocalToolSpec(
            LocalToolOption.RpEnhanced,
            R.string.assistant_page_tool_rp_enhanced_title,
            R.string.assistant_page_tool_rp_enhanced_desc,
            LocalToolCategory.RP,
        ),
        LocalToolSpec(LocalToolOption.CraftGridCraft, category = LocalToolCategory.CRAFT, craftAppId = "gridcraft"),
        LocalToolSpec(LocalToolOption.CraftWordCraft, category = LocalToolCategory.CRAFT, craftAppId = "wordcraft"),
        LocalToolSpec(LocalToolOption.CraftPdfCraft, category = LocalToolCategory.CRAFT, craftAppId = "pdfcraft"),
        LocalToolSpec(LocalToolOption.CraftDeckCraft, category = LocalToolCategory.CRAFT, craftAppId = "deckcraft"),
        LocalToolSpec(LocalToolOption.CraftPhotoCraft, category = LocalToolCategory.CRAFT, craftAppId = "photocraft"),
        LocalToolSpec(LocalToolOption.CraftFilmCraft, category = LocalToolCategory.CRAFT, craftAppId = "filmcraft"),
        LocalToolSpec(LocalToolOption.CraftSoundCraft, category = LocalToolCategory.CRAFT, craftAppId = "soundcraft"),
    )

    private val byOption = specs.associateBy { it.option }

    private val fallbackCraftNames = mapOf(
        "gridcraft" to "GridCraft",
        "wordcraft" to "WordCraft",
        "pdfcraft" to "PdfCraft",
        "deckcraft" to "DeckCraft",
        "photocraft" to "PhotoCraft",
        "filmcraft" to "FilmCraft",
        "soundcraft" to "SoundCraft",
    )

    fun spec(option: LocalToolOption): LocalToolSpec? = byOption[option]

    fun loadCraftApps(context: Context): List<CraftApp> = runCatching {
        context.assets.open("craft/manifest.json").bufferedReader().use { it.readText() }
            .let { JsonInstant.decodeFromString<CraftManifest>(it).apps }
    }.getOrDefault(emptyList())

    fun displayInfo(
        option: LocalToolOption,
        context: Context? = null,
        craftApps: List<CraftApp> = emptyList(),
        stringLookup: ((Int) -> String?)? = null,
    ): LocalToolDisplayInfo? {
        val spec = spec(option) ?: return null
        val lookup = stringLookup ?: defaultStringLookup(context)
        val category = lookup(spec.category.titleRes)?.takeIf { it.isNotBlank() }
            ?: spec.category.name
        val id = option.assistantToolKey()
        if (spec.craftAppId != null) {
            val app = craftApps.firstOrNull { it.id == spec.craftAppId }
            return LocalToolDisplayInfo(
                id = id,
                displayName = app?.name?.takeIf { it.isNotBlank() }
                    ?: fallbackCraftNames[spec.craftAppId]
                    ?: spec.craftAppId,
                subtitle = app?.summary?.takeIf { it.isNotBlank() },
                category = category,
                option = option,
            )
        }
        return LocalToolDisplayInfo(
            id = id,
            displayName = spec.titleRes?.let(lookup)?.takeIf { it.isNotBlank() }
                ?: option::class.simpleName
                ?: id,
            subtitle = spec.descriptionRes?.let(lookup)?.takeIf { it.isNotBlank() },
            category = category,
            option = option,
        )
    }

    private fun defaultStringLookup(context: Context?): (Int) -> String? = { res ->
        val target = context ?: runCatching { GlobalContext.get().get<Context>() }.getOrNull()
        target?.let { runCatching { it.getString(res) }.getOrNull() }
    }
}
