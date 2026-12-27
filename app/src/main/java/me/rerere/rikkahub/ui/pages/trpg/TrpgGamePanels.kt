package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.trpg.domain.ActiveStatus
import me.rerere.rikkahub.data.trpg.domain.ClueStatus
import me.rerere.rikkahub.data.trpg.domain.ProjectionV1
import me.rerere.rikkahub.data.trpg.domain.QuestStatus
import me.rerere.rikkahub.data.trpg.domain.SaveStateV1
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1

enum class TrpgPanelTab(val label: String) {
    OVERVIEW("总览"),
    MAP("地图"),
    SKILLS("技能"),
    INVENTORY("背包"),
    QUESTS("任务"),
    CLUES("线索"),
    LOG("记录"),
    CHARACTER("人物卡"),
    MEMORY("记忆"),
}

@Composable
fun TrpgStatsRow(state: SaveStateV1, projection: ProjectionV1?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TrpgStatPill("HP", state.hp, projection?.maxHp ?: state.hp, Modifier.weight(1f))
        TrpgStatPill("MP", state.mp, projection?.maxMp ?: state.mp, Modifier.weight(1f))
        TrpgStatPill("SAN", state.san, projection?.maxSan ?: state.san, Modifier.weight(1f))
    }
}

@Composable
private fun TrpgStatPill(label: String, value: Int, max: Int, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("$value/$max", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            LinearProgressIndicator(
                progress = { if (max > 0) (value.toFloat() / max).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun TrpgOverviewPanel(
    state: SaveStateV1,
    projection: ProjectionV1?,
    story: StoryDefinitionV1?,
    locationLabel: String,
    chapterLabel: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TrpgSectionCard("当前位置", locationLabel)
        TrpgSectionCard("当前章节", chapterLabel)
        if (state.statuses.isNotEmpty()) {
            TrpgSectionCard("状态", state.statuses.joinToString("、") { it.describe(story) })
        }
        if (state.terminal != null) {
            TrpgSectionCard("结局", endingDisplayName(state.terminal.endingId))
        }
        projection?.let {
            TrpgSectionCard(
                "角色",
                "职业 ${professionDisplayName(it.professionId)} · 等级 ${it.level} · 天赋 ${talentDisplayName(it.talentId)} · 弱点 ${flawDisplayName(it.flawId)}",
            )
        }
    }
}

private fun ActiveStatus.describe(story: StoryDefinitionV1?): String =
    story?.statusDefs?.get(effectDefId) ?: effectDefId

@Composable
fun TrpgMapPanel(state: SaveStateV1, story: StoryDefinitionV1?) {
    val locations = story?.locations.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (locations.isEmpty()) {
            TrpgSectionCard("地图", "暂无地点数据")
            return@Column
        }
        locations.forEach { (id, name) ->
            val current = id == state.locationId
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (current) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(name.ifBlank { id }, style = MaterialTheme.typography.titleMedium)
                    }
                    if (current) Text("所在", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun TrpgSkillsPanel(projection: ProjectionV1?) {
    val ranks = projection?.skillRanks.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ranks.isEmpty()) {
            TrpgSectionCard("技能", "尚未习得技能")
        } else {
            ranks.forEach { (skill, rank) ->
                TrpgSectionCard(skillDisplayName(skill), "等级 $rank / 3")
            }
        }
        projection?.let {
            TrpgSectionCard("五维属性", "力量 ${it.attributes.STR} · 敏捷 ${it.attributes.DEX} · 智识 ${it.attributes.INT} · 感知 ${it.attributes.PER} · 意志 ${it.attributes.WIL}")
        }
    }
}

@Composable
fun TrpgInventoryPanel(state: SaveStateV1, story: StoryDefinitionV1?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.inventory.isEmpty() && state.equipment.isEmpty()) {
            TrpgSectionCard("背包", "背包为空")
        }
        state.inventory.forEach { stack ->
            TrpgSectionCard(story?.items?.get(stack.templateId) ?: stack.templateId, "数量 ${stack.quantity}")
        }
        state.equipment.forEach { equipment ->
            TrpgSectionCard(
                "${story?.items?.get(equipment.templateId) ?: equipment.templateId} · ${equipment.slot}",
                if (equipment.equipped) "已装备（${equipment.instanceId}）" else "未装备（${equipment.instanceId}）",
            )
        }
    }
}

@Composable
fun TrpgQuestsPanel(state: SaveStateV1, story: StoryDefinitionV1?) {
    val visible = state.quests.filter { it.status != QuestStatus.HIDDEN }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (visible.isEmpty()) {
            TrpgSectionCard("任务", "暂无已发现任务")
        }
        visible.forEach { quest ->
            TrpgSectionCard(quest.questId, "${questStatusDisplayName(quest.status)} · 进度 ${quest.progress}")
        }
        val chapters = state.chapterOutcomes
        if (chapters.isNotEmpty()) {
            TrpgSectionCard(
                "章节进度",
                chapters.joinToString(" · ") { "${chapterDisplayName(story, it.chapterId)}：${chapterOutcomeDisplayName(it.outcome)}" },
            )
        }
    }
}

@Composable
fun TrpgCluesPanel(state: SaveStateV1) {
    val revealed = state.clues.filter { it.status == ClueStatus.REVEALED }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (revealed.isEmpty()) {
            TrpgSectionCard("线索", "尚未发现线索")
        }
        revealed.forEach { clue ->
            TrpgSectionCard(clueDisplayName(clue.clueId), clueStatusDisplayName(clue.status))
        }
        val knownNpcs = state.npcs.filter { it.known }
        if (knownNpcs.isNotEmpty()) {
            TrpgSectionCard("已识别人物", knownNpcs.joinToString("、") { "${it.npcId}（关系 ${it.relation}）" })
        }
    }
}

@Composable
fun TrpgCharacterPanel(projection: ProjectionV1?, pcName: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TrpgSectionCard("人物", pcName)
        if (projection != null) {
            TrpgSectionCard("等级", "${projection.level}（成长槽 ${projection.growthSlots}）")
            TrpgSectionCard("生命上限", "${projection.maxHp}")
            TrpgSectionCard("法力上限", "${projection.maxMp}")
            TrpgSectionCard("理智上限", "${projection.maxSan}")
            TrpgSectionCard(
                "构筑",
                "职业 ${professionDisplayName(projection.professionId)} · 天赋 ${talentDisplayName(projection.talentId)} · 弱点 ${flawDisplayName(projection.flawId)} · 套组 ${kitDisplayName(projection.kitId)}",
            )
            TrpgSectionCard("难度", difficultyDisplayName(projection.difficulty))
        }
    }
}

@Composable
fun TrpgMemoryPanel(
    memories: List<me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity>,
    note: String,
    onNoteChange: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.OutlinedTextField(
            value = note,
            onValueChange = onNoteChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("记录一条本档记忆") },
            maxLines = 3,
        )
        androidx.compose.material3.Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text("写入本档记忆")
        }
        if (memories.isEmpty()) {
            TrpgSectionCard("记忆", "本档尚未记录任何记忆；清空记忆会递增 epoch 并删除派生行，已提交回合不受影响，清空后需完成下一回合才能继续写入。")
        }
        memories.sortedByDescending { it.sourceSequence }.forEach { memory ->
            TrpgSectionCard(
                "回合 #${memory.sourceSequence} · ${memoryStatusDisplayName(memory.status)}" +
                    " · 同一回合再次写入会覆盖本条",
                memory.summaryText ?: "（仅向量）",
            )
        }
    }
}

@Composable
fun TrpgSectionCard(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
