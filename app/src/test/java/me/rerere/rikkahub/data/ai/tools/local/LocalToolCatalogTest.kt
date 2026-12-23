package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.craft.CraftAdapter
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftScriptMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.ui.pages.assistant.detail.codeLocalToolOptions
import me.rerere.rikkahub.ui.pages.assistant.detail.isLocalToolAvailableForRole
import me.rerere.rikkahub.ui.pages.assistant.detail.isLocalToolLockedForRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class LocalToolCatalogTest {

    @Test
    fun everyAssistantToolOptionHasCatalogSpec() {
        val missing = assistantAllToolOptions.filter { LocalToolCatalog.spec(it) == null }
        assertTrue("Missing catalog specs: $missing", missing.isEmpty())
        assertEquals(
            LocalToolCatalog.specs.size,
            LocalToolCatalog.specs.map { it.option }.distinct().size,
        )
        assertEquals(assistantAllToolOptions.distinct().size, assistantAllToolOptions.size)
    }

    @Test
    fun displayInfoUsesFrontendResourcesAndCraftManifest() {
        val lookup: (Int) -> String? = { "res:$it" }
        val rpGrep = LocalToolCatalog.displayInfo(LocalToolOption.RpGrep, stringLookup = lookup)
        assertNotNull(rpGrep)
        assertEquals("rp_grep", rpGrep!!.id)
        assertEquals("res:${R.string.assistant_page_tool_rp_grep_title}", rpGrep.displayName)
        assertEquals("res:${R.string.assistant_page_tool_rp_grep_desc}", rpGrep.subtitle)
        assertEquals("res:${R.string.assistant_page_tool_group_rp}", rpGrep.category)

        val bilibili = LocalToolCatalog.displayInfo(LocalToolOption.BilibiliVideo, stringLookup = lookup)!!
        assertEquals("bilibili_video", bilibili.id)
        assertEquals("res:${R.string.assistant_page_local_tools_bilibili_title}", bilibili.displayName)
        assertEquals("res:${R.string.assistant_page_local_tools_bilibili_desc}", bilibili.subtitle)

        val wordCraft = CraftApp(
            id = "wordcraft",
            name = "WordCraft",
            summary = "Word 文档 docx/odt/rtf/md/tex",
            adapter = CraftAdapter.Word,
            scriptMode = CraftScriptMode.JsonObject,
            cli = "wordcraft-cli",
            archiveEntry = "bin/wordcraft-cli",
            version = "0.19.1",
        )
        val craft = LocalToolCatalog.displayInfo(
            LocalToolOption.CraftWordCraft,
            craftApps = listOf(wordCraft),
            stringLookup = lookup,
        )!!
        assertEquals("craft_wordcraft", craft.id)
        assertEquals("WordCraft", craft.displayName)
        assertEquals(wordCraft.summary, craft.subtitle)
        assertEquals("res:${R.string.craft_section_title}", craft.category)
        assertEquals(
            """{"id":"rp_grep","key":"rp_grep","display_name":"显示","category":"分组","enabled":true}""",
            LocalToolDisplayInfo("rp_grep", "显示", null, "分组", LocalToolOption.RpGrep)
                .toJson(enabled = true).toString(),
        )
    }

    @Test
    fun agentTeamBelongsToSystemGroup() {
        val spec = LocalToolCatalog.spec(LocalToolOption.AgentTeam)
        assertNotNull(spec)
        assertEquals(LocalToolCategory.SYSTEM, spec!!.category)
        assertEquals(R.string.assistant_page_local_tools_agent_team_title, spec.titleRes)
        assertEquals(R.string.assistant_page_local_tools_agent_team_desc, spec.descriptionRes)
        assertTrue(LocalToolCatalog.specs.none { it.option == LocalToolOption.AgentTeam && it.category == LocalToolCategory.CODE })

        val info = LocalToolCatalog.displayInfo(LocalToolOption.AgentTeam, stringLookup = { "res:$it" })!!
        assertEquals("agent_team", info.id)
        assertEquals("res:${R.string.system_tool_group}", info.category)
    }

    @Test
    fun assistantFullJsonIncludesResolvedAndAvailableToolMappings() {
        val assistant = Assistant(
            name = "role",
            localTools = listOf(LocalToolOption.RpGrep, LocalToolOption.Worldbook),
        )
        val json = assistant.toFullJson(
            settings = Settings(),
            includeFieldMetadata = false,
            localToolDisplay = { option ->
                LocalToolDisplayInfo(
                    id = option.assistantToolKey(),
                    displayName = "显示-${option.assistantToolKey()}",
                    subtitle = "副标题",
                    category = "分组",
                    option = option,
                )
            },
        )
        assertEquals(
            listOf("rp_grep", "worldbook"),
            json["local_tools"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val resolved = json["local_tools_resolved"]!!.jsonArray
        assertEquals(2, resolved.size)
        assertEquals("rp_grep", resolved[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("显示-rp_grep", resolved[0].jsonObject["display_name"]!!.jsonPrimitive.content)
        assertTrue(resolved.all { it.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean() })

        val available = json["available_local_tools"]!!.jsonArray
        assertEquals(assistantAllToolOptions.distinct().size, available.size)
        assertTrue(available.all { it.jsonObject.containsKey("id") && it.jsonObject.containsKey("display_name") })
        val knowledge = available.first { it.jsonObject["id"]!!.jsonPrimitive.content == "worldbook" }
        assertTrue(knowledge.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        val disabled = available.first { it.jsonObject["id"]!!.jsonPrimitive.content == "phone_use" }
        assertFalse(disabled.jsonObject["enabled"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("显示-phone_use", disabled.jsonObject["display_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun rpEnhancedAndDedupToolsAreRemovedFromCatalogAndNormalizedSettings() {
        assertTrue(LocalToolCatalog.specs.none { it.option == LocalToolOption.RpEnhanced })
        assertTrue(assistantAllToolOptions.none { it == LocalToolOption.RpEnhanced })
        assertTrue(LocalToolCatalog.specs.none { it.option.assistantToolKey().contains("dedup", ignoreCase = true) })
        assertTrue(assistantAllToolOptions.none { it.assistantToolKey().contains("dedup", ignoreCase = true) })

        val normalized = Settings(
            assistants = listOf(
                Assistant(
                    id = Uuid.random(),
                    name = "legacy",
                    localTools = listOf(LocalToolOption.RpEnhanced, LocalToolOption.RpGrep),
                )
            )
        ).normalized().assistants.single()
        assertFalse(LocalToolOption.RpEnhanced in normalized.localTools)
        assertTrue(LocalToolOption.RpGrep in normalized.localTools)

        val json = Assistant(localTools = listOf(LocalToolOption.RpEnhanced)).toFullJson(
            settings = Settings(),
            includeFieldMetadata = false,
            localToolDisplay = { option ->
                LocalToolDisplayInfo(
                    id = option.assistantToolKey(),
                    displayName = "显示-${option.assistantToolKey()}",
                    subtitle = null,
                    category = "分组",
                    option = option,
                )
            },
        )
        assertTrue("rp_dedup" !in json)
        assertTrue("rp_enhanced" !in json)
    }

    @Test
    fun subAgentTeamToolIsSystemOnlyNormalMemoryAndUnlockedForLuxi() {
        val spec = LocalToolCatalog.spec(LocalToolOption.AgentTeam)
        assertNotNull(spec)
        assertEquals(LocalToolCategory.SYSTEM, spec!!.category)
        assertFalse(LocalToolOption.AgentTeam in codeLocalToolOptions())

        val normal = Assistant(name = "normal", memoryMode = AssistantMemoryMode.NORMAL)
        val rp = Assistant(name = "rp", memoryMode = AssistantMemoryMode.RP)
        assertTrue(isLocalToolAvailableForRole(normal, LocalToolOption.AgentTeam))
        assertFalse(isLocalToolAvailableForRole(rp, LocalToolOption.AgentTeam))
        assertFalse(isLocalToolLockedForRole(normal, LocalToolOption.AgentTeam))

        val luxi = Assistant(
            id = DefaultAssistant.id,
            name = "鹿溪",
            memoryMode = AssistantMemoryMode.NORMAL,
            isBuiltIn = true,
        )
        assertFalse(isLocalToolLockedForRole(luxi, LocalToolOption.AgentTeam))
        assertTrue(isLocalToolLockedForRole(luxi, LocalToolOption.Worldbook))
    }
}
