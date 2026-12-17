package me.rerere.rikkahub.data.ai.tools.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.withoutInvalidReferences
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantArchive
import me.rerere.rikkahub.data.model.AssistantRevision
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.ThemeRevision
import me.rerere.rikkahub.ui.theme.presets.LUZZY_THEME_ID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeBuildToolsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() = runBlocking {
        scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        scopes.clear()
    }

    @Test
    fun `builtin luzzy is read only and theme_get returns complete configuration`() = runBlocking {
        val fixture = openFixture()

        val createSchema = fixture.tools.getValue("theme_create").parameters() as InputSchema.Obj
        assertTrue(createSchema.properties.containsKey("id"))
        assertTrue(createSchema.properties.containsKey("based_on"))
        assertTrue(createSchema.properties.containsKey("dry_run"))
        assertNotNull(createSchema.properties["typography"])
        assertNotNull(createSchema.properties["shapes"])
        assertNotNull(createSchema.properties["components"])
        assertNotNull(createSchema.properties["system"])

        val update = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", LUZZY_THEME_ID)
                put("name", "Should Not Write")
            },
        )
        assertFalse(update.bool("ok"))
        assertEquals("read_only", update.string("code"))
        assertTrue(fixture.store.settingsFlow.value.customThemes.isEmpty())
        assertTrue(fixture.store.settingsFlow.value.themeRevisions.isEmpty())

        val save = fixture.call(
            "theme_save",
            buildJsonObject {
                put("id", LUZZY_THEME_ID)
                put("name", "Should Not Write")
            },
        )
        assertFalse(save.bool("ok"))
        assertEquals("read_only", save.string("code"))
        assertTrue(fixture.store.settingsFlow.value.themeRevisions.isEmpty())

        val get = fixture.call("theme_get", buildJsonObject { put("id", LUZZY_THEME_ID) })
        assertTrue(get.bool("ok"))
        val detail = get.obj("theme")
        assertEquals(LUZZY_THEME_ID, detail.string("id"))
        assertTrue(detail.bool("read_only"))
        assertFalse(detail.bool("editable"))
        assertTrue(detail.bool("active"))
        assertTrue(detail.bool("effective"))
        val theme = detail.obj("theme")
        assertTrue(theme.containsKey("typography"))
        assertTrue(theme.containsKey("shapes"))
        assertTrue(theme.containsKey("components"))
        assertTrue(theme.containsKey("system"))
        assertEquals("1.0", theme.string("version"))
        assertEquals("default", theme.obj("typography").string("font_family"))
        assertEquals("elevated", theme.obj("components").string("card_style"))
        assertEquals("system", theme.obj("system").string("color_mode"))

        assertTrue(detail.obj("typography").containsKey("font_size_scale"))
        assertTrue(detail.obj("shapes").containsKey("large_dp"))
        assertTrue(detail.obj("components").containsKey("button_style"))
        assertTrue(detail.obj("system").containsKey("high_contrast"))
        assertEquals("1.0", detail.string("version"))
        val resolved = detail.obj("resolved")
        assertTrue(resolved.containsKey("light"))
        assertTrue(resolved.containsKey("dark"))
        assertTrue((detail["contrast_checks"] as JsonArray).isNotEmpty())
        assertTrue(detail.obj("preview").containsKey("accessibility_warnings"))
        assertTrue(detail.obj("validation").bool("valid"))
        assertTrue((detail["issues"] as JsonArray).isEmpty())
    }

    @Test
    fun `nested patches and imports reject non objects unknown fields and return field issues`() = runBlocking {
        val fixture = openFixture()
        val created = fixture.createTheme("patch-base", "Patch Base")
        assertTrue(created.bool("ok"))

        val nonObject = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", "patch-base")
                put("typography", "invalid")
            },
        )
        assertFalse(nonObject.bool("ok"))
        assertEquals("validation_failed", nonObject.string("code"))
        assertHasIssue(nonObject, "typography", "type")
        assertEquals("Patch Base", fixture.theme("patch-base").name)

        val nullNested = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", "patch-base")
                put("shapes", JsonNull)
            },
        )
        assertFalse(nullNested.bool("ok"))
        assertHasIssue(nullNested, "shapes", "type")

        val unknown = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", "patch-base")
                put(
                    "components",
                    buildJsonObject {
                        put("bogus", 1)
                    },
                )
            },
        )
        assertFalse(unknown.bool("ok"))
        assertHasIssue(unknown, "components.bogus", "unknown_key")
        assertEquals("Patch Base", fixture.theme("patch-base").name)

        val multiple = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", "patch-base")
                put("primary", "#GGGGGG")
                put(
                    "typography",
                    buildJsonObject {
                        put("font_family", "comic")
                        put("font_size_scale", 9.0)
                    },
                )
                put(
                    "shapes",
                    buildJsonObject {
                        put("large_dp", -1)
                    },
                )
                put(
                    "components",
                    buildJsonObject {
                        put("spacing_scale", 5.0)
                        put("card_style", "glass")
                    },
                )
                put(
                    "system",
                    buildJsonObject {
                        put("color_mode", "neon")
                    },
                )
                put(
                    "light_colors",
                    buildJsonObject {
                        put("bogus", "#FFFFFF")
                        put("primary", "#12345")
                    },
                )
            },
        )
        assertFalse(multiple.bool("ok"))
        assertEquals("validation_failed", multiple.string("code"))
        assertHasIssue(multiple, "primary", "color")
        assertHasIssue(multiple, "typography.font_family", "enum")
        assertHasIssue(multiple, "typography.font_size_scale", "range")
        assertHasIssue(multiple, "shapes.large_dp", "range")
        assertHasIssue(multiple, "components.spacing_scale", "range")
        assertHasIssue(multiple, "components.card_style", "enum")
        assertHasIssue(multiple, "system.color_mode", "enum")
        assertHasIssue(multiple, "light_colors.bogus", "unknown_key")
        assertHasIssue(multiple, "light_colors.primary", "color")
        assertEquals("Patch Base", fixture.theme("patch-base").name)

        val imported = fixture.call(
            "theme_import",
            buildJsonObject {
                put(
                    "package",
                    buildJsonObject {
                        put("format", "luzzyri-theme-package-v1")
                        put(
                            "theme",
                            buildJsonObject {
                                put("name", "Bad Import")
                                put("typography", "invalid")
                                put(
                                    "shapes",
                                    buildJsonObject {
                                        put("bogus", 1)
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        assertFalse(imported.bool("ok"))
        assertEquals("validation_failed", imported.string("code"))
        assertHasIssue(imported, "typography", "type")
        assertHasIssue(imported, "shapes.bogus", "unknown_key")

        val nonObjectConfiguration = fixture.call(
            "theme_preview",
            buildJsonObject {
                put("id", "patch-base")
                put("configuration", "invalid")
            },
        )
        assertFalse(nonObjectConfiguration.bool("ok"))
        assertEquals("invalid_argument", nonObjectConfiguration.string("code"))
        assertEquals("configuration", nonObjectConfiguration.string("field"))

        val unknownConfiguration = fixture.call(
            "theme_preview",
            buildJsonObject {
                put("id", "patch-base")
                put(
                    "configuration",
                    buildJsonObject {
                        put(
                            "system",
                            buildJsonObject {
                                put("bogus", true)
                            },
                        )
                    },
                )
            },
        )
        assertFalse(unknownConfiguration.bool("ok"))
        assertHasIssue(unknownConfiguration, "system.bogus", "unknown_key")
    }

    @Test
    fun `contrast checks use AA thresholds alpha blending and transparency warnings`() = runBlocking {
        val fixture = openFixture()
        val created = fixture.createTheme("contrast-theme", "Contrast") {
            put(
                "dark_colors",
                buildJsonObject {
                    put("surface", "#FF000000")
                    put("onSurface", "#FF6C6C6C")
                },
            )
        }
        assertTrue(created.bool("ok"))

        val normal = fixture.call("theme_get", buildJsonObject { put("id", "contrast-theme") })
        val normalDetail = normal.obj("theme")
        val normalCheck = contrastCheck(normalDetail, "dark", "onSurface/surface")
        val normalRatio = normalCheck.double("ratio")
        assertTrue("ratio=$normalRatio", normalRatio in 3.2..4.4)
        assertFalse(normalCheck.bool("aa"))
        assertTrue(normalCheck.bool("aa_large"))
        assertFalse(normalCheck.bool("pass"))
        assertTrue(
            "accessibility_warnings must include aa=false checks",
            warningsContainPair(normalDetail, "dark", "onSurface/surface"),
        )

        val updated = fixture.call(
            "theme_update",
            buildJsonObject {
                put("id", "contrast-theme")
                put("primary", "#80FF0000")
                put(
                    "dark_colors",
                    buildJsonObject {
                        put("onSurface", "#80FFFFFF")
                    },
                )
            },
        )
        assertTrue(updated.bool("ok"))
        val alphaDetail = fixture.call("theme_get", buildJsonObject { put("id", "contrast-theme") }).obj("theme")
        val alphaCheck = contrastCheck(alphaDetail, "dark", "onSurface/surface")
        val alphaRatio = alphaCheck.double("ratio")
        assertTrue("alpha blended ratio=$alphaRatio should be lower than opaque white", alphaRatio in 4.5..6.0)
        assertTrue(alphaCheck.bool("transparent"))
        assertTrue(alphaCheck.bool("alpha_warning"))
        assertTrue(alphaCheck.bool("alpha_blended"))
        assertTrue(alphaCheck.bool("pass"))
        assertTrue(alphaCheck.array("warning_codes").map { it.jsonPrimitive.content }.contains("transparent_color"))
        assertTrue(warningsContainPair(alphaDetail, "dark", "onSurface/surface"))
        assertTrue(
            transparencyWarnings(alphaDetail).any { it.string("field") == "dark_colors.onSurface" }
        )
        assertTrue(
            transparencyWarnings(alphaDetail).any { it.string("field") == "primary" }
        )
        assertTrue(
            alphaDetail.obj("preview").array("accessibility_warnings")
                .any { it.jsonObject.string("code") == "transparent_color" }
        )
    }

    @Test
    fun `export import round trip preserves fields and builtin export auto assigns custom id`() = runBlocking {
        val fixture = openFixture()
        val created = fixture.createTheme("rich-source", "Rich Source") {
            put("primary", "#FF123456")
            put("tertiary", "#80112233")
            put(
                "light_colors",
                buildJsonObject {
                    put("primary", "#FF234567")
                    put("surface", "#FFF7F6F3")
                    put("success", "#FF112233")
                },
            )
            put(
                "dark_colors",
                buildJsonObject {
                    put("surface", "#FF101010")
                    put("info", "#FF445566")
                },
            )
            put(
                "typography",
                buildJsonObject {
                    put("font_family", "serif")
                    put("font_size_scale", 1.2)
                    put("line_height_scale", 1.3)
                },
            )
            put(
                "shapes",
                buildJsonObject {
                    put("extra_small_dp", 2)
                    put("small_dp", 4)
                    put("medium_dp", 6)
                    put("large_dp", 18)
                    put("extra_large_dp", 24)
                },
            )
            put(
                "components",
                buildJsonObject {
                    put("spacing_scale", 1.4)
                    put("shadow_elevation_dp", 8)
                    put("card_style", "outlined")
                    put("button_style", "tonal")
                },
            )
            put(
                "system",
                buildJsonObject {
                    put("color_mode", "dark")
                    put("pure_black_dark", true)
                    put("high_contrast", true)
                },
            )
            put("version", "2.3")
        }
        assertTrue(created.bool("ok"))
        assertNotNull(created["history_revision"]?.jsonPrimitive?.contentOrNull)
        val historyAfterCreate = fixture.call(
            "theme_history",
            buildJsonObject { put("id", "rich-source") },
        )
        assertEquals(1, historyAfterCreate.int("total"))

        val exported = fixture.call("theme_export", buildJsonObject { put("id", "rich-source") })
        assertTrue(exported.bool("ok"))
        val packageObject = exported.obj("package")
        val exportedTheme = packageObject.obj("theme")
        assertEquals("#80112233", exportedTheme.string("tertiary"))

        val imported = fixture.call(
            "theme_import",
            buildJsonObject {
                put("package", packageObject)
                put("new_id", "rich-copy")
            },
        )
        assertTrue(imported.bool("ok"))
        val importedTheme = imported.obj("theme")
        assertEquals("rich-copy", importedTheme.string("id"))
        assertEquals(themeConfig(exportedTheme), themeConfig(importedTheme))
        assertTrue(imported.bool("recoverable"))
        assertNotNull(imported["history_revision"]?.jsonPrimitive?.contentOrNull)

        val builtinExported = fixture.call("theme_export", buildJsonObject { put("id", LUZZY_THEME_ID) })
        val builtinPackage = builtinExported.obj("package")
        val builtinTheme = builtinPackage.obj("theme")
        val builtinImported = fixture.call(
            "theme_import",
            buildJsonObject { put("package", builtinPackage) },
        )
        assertTrue(builtinImported.bool("ok"))
        val importedBuiltin = builtinImported.obj("theme")
        assertNotEquals(LUZZY_THEME_ID, importedBuiltin.string("id"))
        assertTrue(importedBuiltin.string("id").isNotBlank())
        assertEquals(themeConfig(builtinTheme), themeConfig(importedBuiltin))
        val importedId = importedBuiltin.string("id")
        val importedHistory = fixture.call(
            "theme_history",
            buildJsonObject { put("id", importedId) },
        )
        assertTrue(importedHistory.int("total") >= 1)

        val changedTheme = JsonObject(exportedTheme + ("name" to JsonPrimitive("Rich Overwritten")))
        val changedPackage = JsonObject(packageObject + ("theme" to changedTheme))
        val overwrite = fixture.call(
            "theme_import",
            buildJsonObject {
                put("package", changedPackage)
                put("new_id", "rich-source")
                put("overwrite", true)
            },
        )
        assertTrue(overwrite.bool("ok"))
        assertTrue(overwrite.bool("overwrote"))
        assertEquals("Rich Source", overwrite.obj("before").string("name"))
        assertEquals("Rich Overwritten", overwrite.obj("after").string("name"))
        assertTrue(overwrite.array("changed_fields").map { it.jsonPrimitive.content }.contains("name"))
        assertTrue(overwrite.bool("recoverable"))
        assertNotNull(overwrite["archive_history_id"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `theme revisions are capped per theme without changing assistant limits`() {
        val themeA = (1..120).map { index ->
            ThemeRevision(
                id = "theme-a-$index",
                themeId = "theme-a",
                createdAt = index.toLong(),
                reason = "update",
                theme = CustomTheme(id = "theme-a", name = "A"),
            )
        }
        val themeB = (1..120).map { index ->
            ThemeRevision(
                id = "theme-b-$index",
                themeId = "theme-b",
                createdAt = index.toLong(),
                reason = "update",
                theme = CustomTheme(id = "theme-b", name = "B"),
            )
        }
        val assistant = Assistant(name = "Limit Tester")
        val archives = (1..60).map { index ->
            AssistantArchive(id = "archive-$index", assistant = assistant)
        }
        val assistantRevisions = (1..205).map { index ->
            AssistantRevision(id = "assistant-revision-$index", assistantId = assistant.id, assistant = assistant)
        }

        val normalized = Settings(
            customThemes = listOf(CustomTheme(id = "theme-a", name = "A"), CustomTheme(id = "theme-b", name = "B")),
            themeRevisions = themeA + themeB,
            archivedAssistants = archives,
            assistantRevisions = assistantRevisions,
        ).withoutInvalidReferences()

        val a = normalized.themeRevisions.filter { it.themeId == "theme-a" }
        val b = normalized.themeRevisions.filter { it.themeId == "theme-b" }
        assertEquals(100, a.size)
        assertEquals(100, b.size)
        assertEquals(themeA.takeLast(100).map { it.id }, a.map { it.id })
        assertEquals(themeB.takeLast(100).map { it.id }, b.map { it.id })
        assertEquals(50, normalized.archivedAssistants.size)
        assertEquals(200, normalized.assistantRevisions.size)
    }

    @Test
    fun `dry run matches actual writes and activate delete restore are recoverable`() = runBlocking {
        val fixture = openFixture()
        val createDryRun = fixture.call(
            "theme_create",
            buildJsonObject {
                put("id", "dry-create")
                put("name", "Dry Create")
                put("dry_run", true)
            },
        )
        assertTrue(createDryRun.bool("ok"))
        assertTrue(createDryRun.bool("dry_run"))
        assertTrue(createDryRun.bool("would_create"))
        assertFalse(fixture.store.settingsFlow.value.customThemes.any { it.id == "dry-create" })

        val createActual = fixture.call(
            "theme_create",
            buildJsonObject {
                put("id", "dry-create")
                put("name", "Dry Create")
            },
        )
        assertTrue(createActual.bool("ok"))
        assertTrue(createActual.bool("created"))
        assertEquals(
            themeConfig(createDryRun.obj("theme")),
            themeConfig(createActual.obj("theme")),
        )
        assertEquals(1, fixture.history("dry-create").int("total"))

        val created = fixture.createTheme("flow-theme", "Flow")
        assertTrue(created.bool("ok"))
        assertEquals(1, fixture.history("flow-theme").int("total"))
        val initialRevision = fixture.theme("flow-theme").revision

        val updateArgs = { dryRun: Boolean ->
            buildJsonObject {
                put("id", "flow-theme")
                put("name", "Flow Renamed")
                put(
                    "typography",
                    buildJsonObject {
                        put("font_family", "serif")
                    },
                )
                put(
                    "components",
                    buildJsonObject {
                        put("spacing_scale", 1.25)
                        put("card_style", "outlined")
                        put("button_style", "tonal")
                    },
                )
                put("expected_revision", initialRevision)
                put("dry_run", dryRun)
            }
        }

        val updateDry = fixture.call("theme_update", updateArgs(true))
        assertTrue(updateDry.bool("ok"))
        assertTrue(updateDry.bool("dry_run"))
        assertTrue(updateDry.bool("would_write"))
        assertTrue(updateDry.array("modified_fields").map { it.jsonPrimitive.content }.containsAll(listOf("name", "typography", "components")))
        assertEquals("Flow", fixture.theme("flow-theme").name)
        assertEquals(initialRevision, fixture.theme("flow-theme").revision)
        assertEquals(1, fixture.history("flow-theme").int("total"))

        val updateActual = fixture.call("theme_update", updateArgs(false))
        assertTrue(updateActual.bool("ok"))
        assertTrue(updateActual.bool("updated"))
        assertEquals(
            themeConfig(updateDry.obj("after_preview")),
            themeConfig(updateActual.obj("after")),
        )
        assertEquals("Flow Renamed", fixture.theme("flow-theme").name)
        assertEquals("outlined", fixture.theme("flow-theme").components.cardStyle)
        assertEquals("tonal", fixture.theme("flow-theme").components.buttonStyle)
        assertEquals(initialRevision + 1, fixture.theme("flow-theme").revision)
        assertEquals(2, fixture.history("flow-theme").int("total"))
        assertNotNull(updateActual["history_revision"]?.jsonPrimitive?.contentOrNull)

        val stale = fixture.call("theme_update", updateArgs(false))
        assertFalse(stale.bool("ok"))
        assertEquals("revision_conflict", stale.string("code"))

        val activateDry = fixture.call(
            "theme_activate",
            buildJsonObject {
                put("id", "flow-theme")
                put("dry_run", true)
            },
        )
        assertTrue(activateDry.bool("ok"))
        assertTrue(activateDry.bool("dry_run"))
        assertFalse(activateDry.bool("activated"))
        assertEquals(LUZZY_THEME_ID, fixture.store.settingsFlow.value.themeId)

        val activate = fixture.call("theme_activate", buildJsonObject { put("id", "flow-theme") })
        assertTrue(activate.bool("ok"))
        assertTrue(activate.bool("activated"))
        assertEquals("flow-theme", fixture.store.settingsFlow.value.themeId)
        assertTrue(activate.bool("active"))
        assertTrue(activate.bool("effective"))

        val inUse = fixture.call("theme_delete", buildJsonObject { put("id", "flow-theme") })
        assertFalse(inUse.bool("ok"))
        assertEquals("theme_in_use", inUse.string("code"))

        val deleteDry = fixture.call(
            "theme_delete",
            buildJsonObject {
                put("id", "flow-theme")
                put("fallback_to_default", true)
                put("dry_run", true)
            },
        )
        assertTrue(deleteDry.bool("ok"))
        assertTrue(deleteDry.bool("dry_run"))
        assertFalse(deleteDry.bool("deleted"))
        assertEquals("Flow Renamed", deleteDry.obj("before").string("name"))
        assertTrue(deleteDry["after"] is JsonNull)
        assertEquals(listOf("deleted"), deleteDry.array("changed_fields").map { it.jsonPrimitive.content })
        assertTrue(deleteDry.bool("recoverable"))
        assertTrue(fixture.store.settingsFlow.value.customThemes.any { it.id == "flow-theme" })

        val delete = fixture.call(
            "theme_delete",
            buildJsonObject {
                put("id", "flow-theme")
                put("fallback_to_default", true)
            },
        )
        assertTrue(delete.bool("ok"))
        assertTrue(delete.bool("deleted"))
        assertTrue(delete.bool("recoverable"))
        assertTrue(delete["archive_history_id"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true)
        assertFalse(fixture.store.settingsFlow.value.customThemes.any { it.id == "flow-theme" })
        assertEquals(LUZZY_THEME_ID, fixture.store.settingsFlow.value.themeId)
        val deletedArchiveId = delete.string("archive_history_id")

        val historyAfterDelete = fixture.history("flow-theme")
        assertTrue(historyAfterDelete.int("total") >= 3)
        assertTrue(historyAfterDelete.array("revisions").any { it.jsonObject.string("revision") == deletedArchiveId })

        val restoreDry = fixture.call(
            "theme_restore",
            buildJsonObject {
                put("id", "flow-theme")
                put("revision", deletedArchiveId)
                put("dry_run", true)
            },
        )
        assertTrue(restoreDry.bool("ok"))
        assertTrue(restoreDry.bool("dry_run"))
        assertTrue(restoreDry.bool("would_restore"))
        assertTrue(restoreDry["before"] is JsonNull)
        assertEquals("Flow Renamed", restoreDry.obj("after").string("name"))
        assertTrue(restoreDry.array("changed_fields").map { it.jsonPrimitive.content }.contains("restored"))
        assertFalse(fixture.store.settingsFlow.value.customThemes.any { it.id == "flow-theme" })

        val restore = fixture.call(
            "theme_restore",
            buildJsonObject {
                put("id", "flow-theme")
                put("revision", deletedArchiveId)
            },
        )
        assertTrue(restore.bool("ok"))
        assertTrue(restore.bool("restored"))
        assertTrue(restore.bool("recoverable"))
        assertTrue(restore["archive_history_id"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true)
        assertEquals("Flow Renamed", fixture.theme("flow-theme").name)
        assertFalse(restore.bool("active"))
        assertFalse(restore.bool("effective"))
    }

    @Test
    fun `preview returns unified fields and does not save configuration`() = runBlocking {
        val fixture = openFixture()
        fixture.createTheme("preview-theme", "Preview")

        val preview = fixture.call(
            "theme_preview",
            buildJsonObject {
                put("id", "preview-theme")
                put(
                    "configuration",
                    buildJsonObject {
                        put("name", "Preview Changed")
                        put(
                            "components",
                            buildJsonObject {
                                put("card_style", "filled")
                            },
                        )
                    },
                )
            },
        )
        assertTrue(preview.bool("ok"))
        assertTrue(preview.bool("valid"))
        assertTrue(preview.bool("would_modify"))
        assertEquals("preview-theme", preview.string("id"))
        assertEquals("user", preview.string("source"))
        assertFalse(preview.bool("read_only"))
        assertTrue(preview.containsKey("active"))
        assertTrue(preview.containsKey("effective"))
        assertEquals("Preview Changed", preview.obj("theme").string("name"))
        assertTrue(preview.array("changed_fields").map { it.jsonPrimitive.content }.containsAll(listOf("name", "components")))
        assertTrue(preview.obj("diff").array("changed_fields").isNotEmpty())
        assertEquals("Preview", preview.obj("before").string("name"))
        assertTrue(preview.obj("validation").bool("valid"))
        assertTrue(preview.containsKey("resolved"))
        assertTrue((preview["contrast_checks"] as JsonArray).isNotEmpty())
        assertTrue(preview.obj("preview").containsKey("accessibility_warnings"))
        assertEquals("Preview", fixture.theme("preview-theme").name)
    }

    @Test
    fun `concurrent updates merge against latest settings and delete activate stays consistent`() = runBlocking {
        val fixture = openFixture()
        fixture.createTheme("concurrent-theme", "Concurrent")
        val colors = listOf(
            "success" to "#FF112233",
            "warning" to "#FF445566",
            "info" to "#FF778899",
            "primary" to "#FF234567",
            "surface" to "#FFF7F6F3",
            "outline" to "#FF999999",
            "error" to "#FFAA0000",
            "background" to "#FFF0F0F0",
        )
        coroutineScope {
            colors.map { (key, value) ->
                async(Dispatchers.Default) {
                    fixture.call(
                        "theme_update",
                        buildJsonObject {
                            put("id", "concurrent-theme")
                            put("light_colors", buildJsonObject { put(key, value) })
                        },
                    )
                }
            }.awaitAll().forEach { result ->
                assertTrue(result.toString(), result.bool("ok"))
            }
        }
        val finalTheme = fixture.theme("concurrent-theme")
        colors.forEach { (key, value) ->
            assertEquals(value.removePrefix("#").toLong(16), finalTheme.lightColors[key])
        }

        fixture.createTheme("race-theme", "Race")
        coroutineScope {
            val delete = async(Dispatchers.Default) {
                fixture.call(
                    "theme_delete",
                    buildJsonObject {
                        put("id", "race-theme")
                        put("fallback_to_default", true)
                    },
                )
            }
            val activate = async(Dispatchers.Default) {
                fixture.call("theme_activate", buildJsonObject { put("id", "race-theme") })
            }
            val results = listOf(delete, activate).awaitAll()
            assertTrue(results[0].bool("ok"))
            if (results[1].bool("ok")) {
                assertTrue(results[1].bool("activated"))
            } else {
                assertEquals("not_found", results[1].string("code"))
            }
        }
        val settings = fixture.store.settingsFlow.value
        assertTrue(settings.customThemes.none { it.id == "race-theme" })
        assertEquals(LUZZY_THEME_ID, settings.themeId)
    }

    @Test
    fun `theme_save updates existing custom theme with history and never writes builtin`() = runBlocking {
        val fixture = openFixture()
        val saveCreate = fixture.call(
            "theme_save",
            buildJsonObject {
                put("name", "Saved")
                put("primary", "#FF123456")
            },
        )
        assertTrue(saveCreate.bool("ok"))
        assertTrue(saveCreate.bool("created"))
        val id = saveCreate.string("id")
        assertEquals(1, fixture.history(id).int("total"))

        val saveUpdate = fixture.call(
            "theme_save",
            buildJsonObject {
                put("id", id)
                put("name", "Saved Again")
            },
        )
        assertTrue(saveUpdate.bool("ok"))
        assertFalse(saveUpdate.bool("created"))
        assertTrue(saveUpdate.bool("saved"))
        assertEquals("Saved Again", fixture.theme(id).name)
        assertEquals(2, fixture.history(id).int("total"))

        val builtin = fixture.call(
            "theme_save",
            buildJsonObject {
                put("id", LUZZY_THEME_ID)
                put("name", "Nope")
            },
        )
        assertFalse(builtin.bool("ok"))
        assertEquals("read_only", builtin.string("code"))
    }

    private suspend fun openFixture(
        themeId: String = LUZZY_THEME_ID,
        customThemes: List<CustomTheme> = emptyList(),
        revisions: List<ThemeRevision> = emptyList(),
    ): Fixture {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scopes += scope
        val file = File(temp.newFolder(), "settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        val store = SettingsStore(dataStore, scope)
        val assistant = Assistant(
            name = "Theme Tester",
            localTools = listOf(LocalToolOption.ThemeBuild),
        )
        store.update { settings ->
            settings.copy(
                assistants = listOf(assistant),
                assistantId = assistant.id,
                themeId = themeId,
                customThemes = customThemes,
                themeRevisions = revisions,
            )
        }
        val tools = buildThemeTools(store, assistant.id.toString()).associateBy { it.name }
        return Fixture(store, tools)
    }

    private class Fixture(
        val store: SettingsStore,
        val tools: Map<String, Tool>,
    ) {
        suspend fun call(name: String, input: JsonObject = JsonObject(emptyMap())): JsonObject {
            val output = tools.getValue(name).execute(input)
            val text = output.filterIsInstance<UIMessagePart.Text>().single().text
            return Json.parseToJsonElement(text).jsonObject
        }

        suspend fun createTheme(
            id: String,
            name: String,
            configure: JsonObjectBuilder.() -> Unit = {},
        ): JsonObject = call(
            "theme_create",
            buildJsonObject {
                put("id", id)
                put("name", name)
                configure()
            },
        )

        suspend fun history(id: String): JsonObject =
            call("theme_history", buildJsonObject { put("id", id) })

        fun theme(id: String): CustomTheme =
            store.settingsFlow.value.customThemes.first { it.id == id }
    }
}

private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

private fun JsonObject.array(key: String): JsonArray = getValue(key).jsonArray

private fun JsonObject.bool(key: String): Boolean = getValue(key).jsonPrimitive.booleanOrNull ?: false

private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

private fun JsonObject.double(key: String): Double = getValue(key).jsonPrimitive.content.toDouble()

private fun assertHasIssue(result: JsonObject, field: String, code: String) {
    val issues = result["issues"] as? JsonArray
    assertNotNull("Missing issues in $result", issues)
    assertTrue(
        "Expected issue $field/$code in $issues",
        issues!!.any { issue ->
            val obj = issue.jsonObject
            obj["field"]?.jsonPrimitive?.content == field &&
                obj["code"]?.jsonPrimitive?.content == code
        },
    )
}

private fun contrastCheck(detail: JsonObject, scheme: String, pair: String): JsonObject =
    detail.array("contrast_checks")
        .map { it.jsonObject }
        .first { it.string("scheme") == scheme && it.string("pair") == pair }

private fun warningsContainPair(detail: JsonObject, scheme: String, pair: String): Boolean =
    detail.array("accessibility_warnings")
        .map { it.jsonObject }
        .any { it["scheme"]?.jsonPrimitive?.contentOrNull == scheme && it["pair"]?.jsonPrimitive?.contentOrNull == pair }

private fun transparencyWarnings(detail: JsonObject): List<JsonObject> =
    detail.array("transparency_warnings").map { it.jsonObject }

private fun themeConfig(theme: JsonObject): JsonObject = JsonObject(
    listOf(
        "name", "primary", "secondary", "tertiary",
        "light_colors", "dark_colors", "typography", "shapes", "components", "system", "version",
    ).associateWith { key -> theme.getValue(key) },
)
