package me.rerere.rikkahub.ui.pages.setting

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderKeyModelGroup
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 多密钥模型弹层的分组/过滤/去重逻辑。
 *
 * 覆盖任务要求：多组去重、单组不显示标题、组内搜索过滤、失败组保留、全选只作用于可见项。
 */
class ProviderModelGroupsTest {

    private fun model(id: String) = Model(
        id = Uuid.random(),
        modelId = id,
        displayName = id,
    )

    private fun group(label: String, vararg modelIds: String, error: String? = null) =
        ProviderKeyModelGroup(
            keyId = Uuid.random(),
            label = label,
            models = modelIds.map(::model),
            error = error,
        )

    @Test
    fun `same model seen by several keys is rendered once and tagged with key count`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o", "gpt-4o-mini"),
                group("密钥 2 · …bbbb", "gpt-4o", "claude-3"),
            ),
            filterText = "",
        )

        assertEquals(2, sections.size)
        // 共享模型只在第一组出现，避免同一行重复两遍
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), sections[0].models.map { it.modelId })
        assertEquals(listOf("claude-3"), sections[1].models.map { it.modelId })

        // 被两把密钥看到的标 2，只被一把看到的标 1（不显示标签）
        assertEquals(2, sections[0].keyCounts["gpt-4o"])
        assertEquals(1, sections[0].keyCounts["gpt-4o-mini"])
        assertEquals(1, sections[1].keyCounts["claude-3"])
    }

    @Test
    fun `only one group means the picker keeps its flat list`() {
        val sections = buildModelGroupSections(
            groups = listOf(group("密钥 1 · …aaaa", "gpt-4o", "gpt-4o-mini")),
            filterText = "",
        )

        // 单密钥时不出现分组标题，模型按原顺序平铺
        assertEquals(1, sections.size)
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), sections.single().models.map { it.modelId })
        assertEquals(2, sections.single().totalModelCount)
    }

    @Test
    fun `search filters inside each group and drops groups left empty`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o", "text-embedding-3"),
                group("密钥 2 · …bbbb", "claude-3", "claude-3-haiku"),
            ),
            filterText = "claude",
        )

        // 第一组过滤后为空 → 整组不显示
        assertEquals(1, sections.size)
        assertEquals("密钥 2 · …bbbb", sections.single().label)
        assertEquals(listOf("claude-3", "claude-3-haiku"), sections.single().models.map { it.modelId })
        // 标题上的总数仍是该密钥的完整模型数，不随搜索变化
        assertEquals(2, sections.single().totalModelCount)
    }

    @Test
    fun `failed group is kept so its error stays visible`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o"),
                group("密钥 2 · …bbbb", error = "401 Unauthorized"),
            ),
            filterText = "",
        )

        assertEquals(2, sections.size)
        val failed = sections[1]
        assertEquals("密钥 2 · …bbbb", failed.label)
        assertEquals("401 Unauthorized", failed.error)
        assertTrue(failed.models.isEmpty())
        // 失败组不参与去重计数
        assertEquals(1, sections[0].keyCounts["gpt-4o"])
    }

    @Test
    fun `failed group survives an active search even without matching models`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o"),
                group("密钥 2 · …bbbb", error = "timeout"),
            ),
            filterText = "claude",
        )

        // 第一组被搜索过滤掉，失败组必须保留（否则用户看不到失败原因）
        assertEquals(1, sections.size)
        assertEquals("timeout", sections.single().error)
    }

    @Test
    fun `select all only covers models visible after filtering`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o", "claude-3"),
                group("密钥 2 · …bbbb", "claude-3-haiku"),
            ),
            filterText = "claude",
        )

        // 「全选」作用于过滤后的可见模型，而不是全部分组的完整列表
        assertEquals(
            listOf("claude-3", "claude-3-haiku"),
            sections.visibleModels().map { it.modelId },
        )

        // 没有搜索时则覆盖全部去重后的模型
        val all = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "gpt-4o", "claude-3"),
                group("密钥 2 · …bbbb", "claude-3", "claude-3-haiku"),
            ),
            filterText = "",
        )
        assertEquals(
            listOf("gpt-4o", "claude-3", "claude-3-haiku"),
            all.visibleModels().map { it.modelId },
        )
    }

    @Test
    fun `group order follows the key entry order`() {
        val sections = buildModelGroupSections(
            groups = listOf(
                group("密钥 1 · …aaaa", "a"),
                group("密钥 2 · …bbbb", "b"),
                group("密钥 3 · …cccc", "c"),
            ),
            filterText = "",
        )

        assertEquals(
            listOf("密钥 1 · …aaaa", "密钥 2 · …bbbb", "密钥 3 · …cccc"),
            sections.map { it.label },
        )
    }

    @Test
    fun `quota source label is null for single key and non openai providers`() {
        // 单密钥 / 旧 apiKey 路径无需标注
        assertNull(quotaSourceKeyLabel(ProviderSetting.OpenAI(apiKey = "sk-single")))

        // 只有一把可用密钥时不标注（没有信息量）
        val singleActive = ProviderSetting.OpenAI(
            keyEntries = listOf(
                me.rerere.ai.provider.ProviderKeyEntry(key = "sk-1234567890aaaa"),
                me.rerere.ai.provider.ProviderKeyEntry(key = "sk-disabled", enabled = false),
            )
        )
        assertNull(quotaSourceKeyLabel(singleActive))

        // 多把可用密钥时标注第一把（与 ai 层 auxiliaryKey 一致）
        val multi = ProviderSetting.OpenAI(
            keyEntries = listOf(
                me.rerere.ai.provider.ProviderKeyEntry(key = "sk-1234567890aaaa"),
                me.rerere.ai.provider.ProviderKeyEntry(key = "sk-1234567890bbbb"),
            )
        )
        assertEquals("密钥 1 · …aaaa", quotaSourceKeyLabel(multi))
    }
}
