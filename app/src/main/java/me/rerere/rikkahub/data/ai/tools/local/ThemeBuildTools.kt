package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

internal fun buildThemeTools(store: SettingsStore, ownerId: String): List<Tool> {
    fun Settings.requireAccess() {
        require(assistants.any { it.id.toString() == ownerId && LocalToolOption.ThemeBuild in it.effectiveLocalTools }) {
            "Theme building is disabled for this role."
        }
    }
    val builtin = LuzzyThemePreset.id
    fun fields(vararg fields: Pair<String, String>) = buildJsonObject {
        fields.forEach { (name, description) ->
            put(name, buildJsonObject { put("type", "string"); put("description", description) })
        }
    }
    fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    fun JsonObject.color(key: String): Long? = string(key)?.let { value ->
        require(value.matches(Regex("#[0-9a-fA-F]{6}"))) { "Use #RRGGBB for $key." }
        0xFF000000L or value.drop(1).toLong(16)
    }
    return listOf(
        Tool("theme_list", "List installed theme packages and the active theme.") {
            val settings = store.awaitLoaded().apply { requireAccess() }
            listOf(UIMessagePart.Text(JsonInstant.encodeToString(settings.customThemes)),
                UIMessagePart.Text("Active: ${settings.themeId}. Built-in: $builtin."))
        },
        Tool(
            name = "theme_save",
            description = "Create or edit a theme package. Omit id to create, or use an existing package id to update. The user can activate it in Theme settings.",
            parameters = { InputSchema.Obj(fields("id" to "Existing package ID", "name" to "Theme name",
                "primary" to "Primary #RRGGBB", "secondary" to "Optional secondary #RRGGBB",
                "tertiary" to "Optional tertiary #RRGGBB")) },
            execute = { input ->
                val args = input.jsonObject
                val id = args.string("id") ?: Uuid.random().toString()
                require(id != builtin) { "The built-in warm gray theme is read-only." }
                store.update { settings ->
                    settings.requireAccess()
                    val previous = settings.customThemes.firstOrNull { it.id == id }
                    require(previous != null || args.string("id") == null) { "Theme package does not exist." }
                    val name = args.string("name")?.trim() ?: previous?.name.orEmpty()
                    require(name.length in 1..60) { "Provide a theme name of 1–60 characters." }
                    val primary = args.color("primary") ?: previous?.primaryColorArgb ?: error("Provide a primary color.")
                    val theme = CustomTheme(id, name, primary,
                        args.color("secondary") ?: previous?.secondaryColorArgb,
                        args.color("tertiary") ?: previous?.tertiaryColorArgb)
                    settings.copy(customThemes = if (previous == null) settings.customThemes + theme
                    else settings.customThemes.map { if (it.id == id) theme else it })
                }
                listOf(UIMessagePart.Text("Theme package saved: $id"))
            },
        ),
        Tool(
            name = "theme_delete",
            description = "Delete a custom theme package. The active theme falls back to warm gray if needed.",
            parameters = { InputSchema.Obj(fields("id" to "Theme package ID"), listOf("id")) },
            needsApproval = { true },
            execute = { input ->
                val id = input.jsonObject.string("id") ?: error("Provide a theme ID.")
                require(id != builtin) { "The built-in warm gray theme is read-only." }
                store.update { settings ->
                    settings.requireAccess()
                    require(settings.customThemes.any { it.id == id }) { "Theme package does not exist." }
                    settings.copy(customThemes = settings.customThemes.filterNot { it.id == id },
                        themeId = if (settings.themeId == id) builtin else settings.themeId)
                }
                listOf(UIMessagePart.Text("Theme package deleted."))
            },
        ),
    )
}
