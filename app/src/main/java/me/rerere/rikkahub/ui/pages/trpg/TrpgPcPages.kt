package me.rerere.rikkahub.ui.pages.trpg

import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.MoneyBag02
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.trpg.domain.Attributes
import me.rerere.rikkahub.data.trpg.domain.TrpgAttribute
import me.rerere.rikkahub.data.trpg.domain.TrpgRegistry
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgPcSummary
import me.rerere.rikkahub.data.trpg.rules.TrpgGrowthRules
import me.rerere.rikkahub.ui.components.ui.StudioHeading
import me.rerere.rikkahub.ui.components.ui.StudioPageSurface
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.StudioStatusPanel
import me.rerere.rikkahub.ui.context.LocalNavController
import org.koin.compose.koinInject

@Composable
fun TrpgPcsPage() {
    val repository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    var pcs by remember { mutableStateOf<List<TrpgPcSummary>>(emptyList()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refreshKey) {
        runCatching { pcs = repository.listPcs() }.onFailure { error = it.message }
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_pc_library),
        subtitle = "${pcs.size} 个持久角色 · 跨存档保留成长",
        actions = {
            IconButton(onClick = { navController.navigate(Screen.TrpgPcNew) }) {
                Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.trpg_create_pc))
            }
        },
    ) { innerPadding, _ ->
        var archivedOnly by rememberSaveable { mutableStateOf(false) }
        val visiblePcs = pcs.filter { it.pc.archived == archivedOnly }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (pcs.isNotEmpty()) {
                    item("pcs-filter") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !archivedOnly,
                                onClick = { archivedOnly = false },
                                label = { Text("可出发  ${pcs.count { !it.pc.archived }}") },
                            )
                            FilterChip(
                                selected = archivedOnly,
                                onClick = { archivedOnly = true },
                                label = { Text("已归档  ${pcs.count { it.pc.archived }}") },
                            )
                        }
                    }
                }
            if (error != null) {
                item("pcs-error") {
                    StudioPageSurface {
                        StudioStatusPanel(stringResource(R.string.trpg_error_title), error)
                    }
                }
            }
            if (pcs.isEmpty()) {
                item("pcs-empty") {
                    StudioPageSurface {
                        StudioStatusPanel(stringResource(R.string.trpg_no_pcs), stringResource(R.string.trpg_no_pcs_desc))
                    }
                }
            } else if (visiblePcs.isEmpty()) {
                item("pcs-filter-empty") {
                    Text(
                        if (archivedOnly) "没有归档的角色" else "没有可出发的角色，可在归档中恢复。",
                        modifier = Modifier.padding(vertical = 24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(visiblePcs, key = { it.pc.pcId }) { pc ->
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { navController.navigate(Screen.TrpgPc(pc.pc.pcId)) }
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Lv.${pc.level}",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(pc.pc.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${professionDisplayName(pc.pc.professionId)} · ${"%.1f".format(pc.balanceUnits / 4.0)} GP",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            stringResource(R.string.trpg_pc_stats, pc.earnedUnits, pc.saveCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Icon(HugeIcons.ArrowRight01, contentDescription = null)
                }
                }
            }
        }
    }
}

@Composable
fun TrpgPcNewPage() {
    val repository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val registry = TrpgRegistry.standard
    var name by remember { mutableStateOf("") }
    var professionId by remember { mutableStateOf(registry.professions.keys.first()) }
    var points by remember { mutableStateOf(mapOf<TrpgAttribute, Int>()) }
    var skills by remember { mutableStateOf(mapOf<String, Int>()) }
    var talentId by remember { mutableStateOf("") }
    var flawId by remember { mutableStateOf("") }
    var kitId by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val profession = registry.professions[professionId] ?: registry.professions.values.first()
    val pointsUsed = points.values.sum()

    fun resetFor(professionId: String) {
        val p = registry.professions[professionId] ?: return
        talentId = p.talentPool.first()
        flawId = registry.flaws.keys.first()
        kitId = p.startingKits.first()
        skills = p.allowedSkills.take(2).associateWith { 1 }
    }
    LaunchedEffect(professionId) {
        if (talentId.isBlank()) resetFor(professionId)
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_create_pc),
        subtitle = "属性、技能、天赋与起始套组",
    ) { innerPadding, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StudioHeading("角色档案", "先选职业，再分配属性和技能。切换职业会重置技能、天赋、缺陷与套组。")
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text(stringResource(R.string.trpg_pc_name)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            StudioSectionHeading(stringResource(R.string.trpg_profession))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                registry.professions.keys.forEach { id ->
                    FilterChip(
                        selected = professionId == id,
                        onClick = { professionId = id; resetFor(id) },
                        label = { Text(professionDisplayName(id)) },
                    )
                }
            }
            HorizontalDivider()
            StudioSectionHeading(stringResource(R.string.trpg_attributes, pointsUsed))
            Text("剩余 ${5 - pointsUsed} 点", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            TrpgAttribute.entries.forEach { attribute ->
                val base = 2
                val extra = points[attribute] ?: 0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${attribute.label()}  ${base + extra}", modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "降低 ${attribute.label()}" },
                            onClick = { if (extra > 0) points = points + (attribute to extra - 1) },
                            enabled = extra > 0,
                        ) { Text("−") }
                        IconButton(
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "提高 ${attribute.label()}" },
                            onClick = {
                                if (pointsUsed < 5 && base + extra < 4) points = points + (attribute to extra + 1)
                            },
                            enabled = pointsUsed < 5 && base + extra < 4,
                        ) { Text("+") }
                    }
                }
            }
            HorizontalDivider()
            StudioSectionHeading(stringResource(R.string.trpg_skills))
            profession.allowedSkills.forEach { skill ->
                val rank = skills[skill] ?: 0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${registry.skills[skill] ?: skill}  $rank", modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "降低 ${registry.skills[skill] ?: skill}" },
                            onClick = {
                            if (rank > 0) skills = skills + (skill to rank - 1)
                        }, enabled = rank > 0) { Text("−") }
                        IconButton(
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "提高 ${registry.skills[skill] ?: skill}" },
                            onClick = {
                            if (rank < 1) skills = skills + (skill to rank + 1)
                        }, enabled = rank < 1) { Text("+") }
                    }
                }
            }
            Text(
                stringResource(R.string.trpg_skill_budget_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            StudioSectionHeading(stringResource(R.string.trpg_talent))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profession.talentPool.forEach { id ->
                    FilterChip(selected = talentId == id, onClick = { talentId = id }, label = { Text(talentDisplayName(id)) })
                }
            }
            StudioSectionHeading(stringResource(R.string.trpg_flaw))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                registry.flaws.keys.forEach { id ->
                    FilterChip(selected = flawId == id, onClick = { flawId = id }, label = { Text(flawDisplayName(id)) })
                }
            }
            StudioSectionHeading(stringResource(R.string.trpg_kit))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profession.startingKits.forEach { id ->
                    FilterChip(selected = kitId == id, onClick = { kitId = id }, label = { Text(kitDisplayName(id)) })
                }
            }
            if (error != null) {
                Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = {
                    val attributes = Attributes.fresh(points)
                    val normalizedSkills = skills.filterValues { it > 0 }
                    busy = true
                    scope.launch {
                        runCatching {
                            repository.createPc(
                                name = name,
                                professionId = professionId,
                                attributes = attributes,
                                skills = normalizedSkills,
                                talentId = talentId,
                                flawId = flawId,
                                kitId = kitId,
                            )
                        }.onSuccess { pcId -> navController.navigate(Screen.TrpgPc(pcId)) }
                            .onFailure { error = it.message }
                        busy = false
                    }
                },
                enabled = !busy && name.isNotBlank() && pointsUsed == 5 && talentId.isNotBlank() && flawId.isNotBlank() && kitId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(if (busy) R.string.trpg_creating else R.string.trpg_create_pc)) }
        }
    }
}

@Composable
fun TrpgPcPage(pcId: String) {
    val repository: TrpgContentRepository = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<TrpgPcSummary?>(null) }
    var ledger by remember { mutableStateOf<me.rerere.rikkahub.data.trpg.rules.PcLedgerStateV1?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var allocateSkill by remember { mutableStateOf<String?>(null) }
    var respec by remember { mutableStateOf(false) }

    LaunchedEffect(refreshKey) {
        runCatching {
            summary = repository.getPc(pcId)
            ledger = repository.getPcLedger(pcId)
        }.onFailure { error = it.message }
    }
    val pc = summary
    val build = pc?.build

    TrpgChatScaffold(
        title = pc?.pc?.name ?: stringResource(R.string.trpg_pc),
        subtitle = pc?.let { "${it.level}级 · 余额 ${"%.1f".format(it.balanceUnits / 4.0)} GP" },
    ) { innerPadding, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (pc == null || build == null) {
                StudioStatusPanel(stringResource(R.string.trpg_error_title), error)
                return@Column
            }
            StudioHeading(
                title = pc.pc.name,
                description = "${professionDisplayName(build.professionId)} · Lv.${pc.level}" +
                    if (pc.pc.archived) " · " + stringResource(R.string.trpg_archived) else "",
            )
            Text(
                stringResource(R.string.trpg_pc_balance, "%.1f".format(pc.balanceUnits / 4.0)),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            HorizontalDivider()
            StudioSectionHeading("属性成长")
            TrpgAttribute.entries.forEach { attribute ->
                val value = build.attributes.get(attribute)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${attribute.label()}  $value", modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            scope.launch {
                                runCatching { repository.allocateGrowth(pcId, attribute = attribute) }
                                    .onFailure { error = it.message }
                                refreshKey += 1
                            }
                        },
                        enabled = (ledger?.balanceUnits ?: 0) >= 4 && value < 5,
                    ) { Text(stringResource(R.string.trpg_upgrade)) }
                }
            }
            StudioSectionHeading(stringResource(R.string.trpg_skills))
            val allowedSkills = TrpgRegistry.standard.professions[build.professionId]?.allowedSkills.orEmpty()
            (build.skills.keys + allowedSkills).distinct().forEach { skill ->
                val rank = build.skills[skill] ?: 0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${skillDisplayName(skill)}  $rank", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            allocateSkill = skill
                            scope.launch {
                                runCatching { repository.allocateGrowth(pcId, skillId = skill) }
                                    .onFailure { error = it.message }
                                refreshKey += 1
                            }
                        },
                        enabled = rank < 3 && (ledger?.balanceUnits ?: 0) >= 4,
                    ) { Text(stringResource(R.string.trpg_upgrade)) }
                }
            }
            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            runCatching { repository.setPcArchived(pcId, !pc.pc.archived) }
                                .onFailure { error = it.message }
                            refreshKey += 1
                        }
                    },
                ) {
                    Text(stringResource(if (pc.pc.archived) R.string.trpg_unarchive else R.string.trpg_archive))
                }
                OutlinedButton(onClick = { respec = true }) {
                    Icon(HugeIcons.MoneyBag02, contentDescription = null)
                    Text(stringResource(R.string.trpg_respec), modifier = Modifier.padding(start = 4.dp))
                }
            }
            StudioSectionHeading(stringResource(R.string.trpg_ledger))
            ledger?.entries?.forEach { entry ->
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(
                    "${ledgerKindDisplayName(entry.entryKind)}  ${if (entry.currencyDeltaUnits >= 0) "+" else ""}${entry.currencyDeltaUnits} u",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(entry.opId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            }
            if (error != null) {
                Text(error ?: "", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (respec) {
        val allocatable = ledger?.entries?.let(TrpgGrowthRules::remainingAllocationOpIds).orEmpty()
        ReadingDialog(
            onDismissRequest = { respec = false },
            title = { Text(stringResource(R.string.trpg_respec)) },
            text = {
                Text(
                    if (allocatable.isEmpty()) "没有可洗点的成长项"
                    else "将对 ${allocatable.size} 项成长执行洗点，每项收取 1 GP 手续费。"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = allocatable.isNotEmpty(),
                    onClick = {
                        respec = false
                        scope.launch {
                            runCatching { repository.respecPc(pcId, allocatable) }
                                .onFailure { error = it.message }
                            refreshKey += 1
                        }
                    },
                ) { Text(stringResource(R.string.trpg_respec), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { respec = false }) { Text(stringResource(R.string.trpg_cancel)) } },
        )
    }
}

private fun TrpgAttribute.label(): String = when (this) {
    TrpgAttribute.STR -> "力量 STR"
    TrpgAttribute.DEX -> "敏捷 DEX"
    TrpgAttribute.INT -> "智识 INT"
    TrpgAttribute.PER -> "感知 PER"
    TrpgAttribute.WIL -> "意志 WIL"
}
