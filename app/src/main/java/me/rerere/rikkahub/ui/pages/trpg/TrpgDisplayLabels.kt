package me.rerere.rikkahub.ui.pages.trpg

import me.rerere.rikkahub.data.trpg.domain.ChapterOutcome
import me.rerere.rikkahub.data.trpg.domain.CheckDegree
import me.rerere.rikkahub.data.trpg.domain.ClueStatus
import me.rerere.rikkahub.data.trpg.domain.Difficulty
import me.rerere.rikkahub.data.trpg.domain.QuestStatus
import me.rerere.rikkahub.data.trpg.domain.ResourceKind
import me.rerere.rikkahub.data.trpg.domain.TrpgAttribute
import me.rerere.rikkahub.data.trpg.rules.LedgerEntryKind

internal fun professionDisplayName(id: String): String = when (id) {
    "wanderer" -> "流浪者"
    "scholar" -> "学者"
    "warden" -> "守林人"
    else -> id
}

internal fun talentDisplayName(id: String): String = when (id) {
    "keen_eyes" -> "锐目"
    "stout_heart" -> "坚心"
    "calm_mind" -> "静心"
    else -> id
}

internal fun flawDisplayName(id: String): String = when (id) {
    "reckless" -> "鲁莽"
    "sheltered" -> "温室之人"
    "hunted" -> "被追猎者"
    else -> id
}

internal fun kitDisplayName(id: String): String = when (id) {
    "traveler_kit" -> "旅者套组"
    "field_kit" -> "外勤套组"
    "scholar_kit" -> "学者套组"
    else -> id
}

internal fun skillDisplayName(id: String): String = when (id) {
    "stealth" -> "潜行"
    "survival" -> "求生"
    "persuasion" -> "交涉"
    "lore" -> "博识"
    "medicine" -> "医术"
    "intimidate" -> "威吓"
    else -> id
}

internal fun attributeDisplayName(attribute: TrpgAttribute): String = when (attribute) {
    TrpgAttribute.STR -> "力量 STR"
    TrpgAttribute.DEX -> "敏捷 DEX"
    TrpgAttribute.INT -> "智识 INT"
    TrpgAttribute.PER -> "感知 PER"
    TrpgAttribute.WIL -> "意志 WIL"
}

internal fun difficultyDisplayName(difficulty: Difficulty): String = when (difficulty) {
    Difficulty.EASY -> "轻松"
    Difficulty.STANDARD -> "标准"
    Difficulty.HARD -> "艰难"
}

internal fun difficultyDisplayName(raw: String): String =
    Difficulty.entries.firstOrNull { it.name == raw }?.let(::difficultyDisplayName) ?: raw

internal fun ledgerKindDisplayName(kind: LedgerEntryKind): String = when (kind) {
    LedgerEntryKind.GRANT -> "成长奖励"
    LedgerEntryKind.ALLOCATE -> "属性 / 技能提升"
    LedgerEntryKind.REFUND -> "洗点返还"
    LedgerEntryKind.RESPEC_FEE -> "洗点手续费"
    LedgerEntryKind.ADMIN_CORRECTION -> "调整"
}

internal fun resourceDisplayName(kind: ResourceKind): String = when (kind) {
    ResourceKind.HP -> "生命"
    ResourceKind.MP -> "法力"
    ResourceKind.SAN -> "理智"
}

internal fun resourceDisplayName(raw: String): String =
    ResourceKind.entries.firstOrNull { it.name == raw }?.let(::resourceDisplayName) ?: raw

internal fun degreeDisplayName(degree: CheckDegree): String = when (degree) {
    CheckDegree.CRITICAL_SUCCESS -> "大成功"
    CheckDegree.EXCEPTIONAL_SUCCESS -> "卓越成功"
    CheckDegree.SUCCESS -> "成功"
    CheckDegree.FAILURE -> "失败"
    CheckDegree.MAJOR_FAILURE -> "重大失败"
    CheckDegree.CRITICAL_FAILURE -> "大失败"
}

internal fun questStatusDisplayName(status: QuestStatus): String = when (status) {
    QuestStatus.HIDDEN -> "未发现"
    QuestStatus.ACTIVE -> "进行中"
    QuestStatus.COMPLETED -> "已完成"
    QuestStatus.FAILED -> "已失败"
}

internal fun clueStatusDisplayName(status: ClueStatus): String = when (status) {
    ClueStatus.HIDDEN -> "未揭示"
    ClueStatus.REVEALED -> "已揭示"
}

internal fun chapterOutcomeDisplayName(outcome: ChapterOutcome): String = when (outcome) {
    ChapterOutcome.LOCKED -> "未解锁"
    ChapterOutcome.ACTIVE -> "进行中"
    ChapterOutcome.COMPLETED -> "已完成"
    ChapterOutcome.PARTIAL -> "部分完成"
    ChapterOutcome.FAILED -> "失败"
}

internal fun endingDisplayName(endingId: String): String = when (endingId) {
    "dawn-return" -> "黎明归来"
    "lost-fog" -> "迷失雾中"
    else -> endingId
}

internal fun locationDisplayName(story: me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1?, locationId: String): String =
    story?.locations?.get(locationId)?.takeIf { it.isNotBlank() } ?: locationId

internal fun chapterDisplayName(story: me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1?, chapterId: String): String =
    story?.chapters?.firstOrNull { it.chapterId == chapterId }?.title?.takeIf { it.isNotBlank() } ?: chapterId

internal fun clueDisplayName(clueId: String): String = when (clueId) {
    "cipher-note" -> "潮汐暗号"
    else -> clueId
}

internal fun turnPhaseDisplayName(phase: String): String = when (phase) {
    "OPEN" -> "待开始"
    "GENERATING" -> "生成中"
    "TOOLS_PENDING" -> "等待规则结算"
    "PLAN_READY" -> "计划就绪"
    "NARRATING" -> "叙事生成中"
    "READY" -> "等待提交"
    "INTERRUPTED" -> "已中断，可继续"
    "RETRYABLE_FAILED" -> "可重试失败"
    "STATE_LIMIT" -> "状态超限"
    "ROUTE_DRIFT" -> "模型路由已变化"
    "NEEDS_USER_INPUT" -> "等待玩家输入"
    "LIMIT_REACHED" -> "达到请求上限"
    "COMMITTED" -> "已提交"
    "CANCELLED" -> "已取消"
    "CONFLICT" -> "冲突"
    "FAILED_PROTOCOL" -> "协议失败"
    "FAILED_RULE" -> "规则失败"
    else -> phase
}

internal fun memoryStatusDisplayName(status: String): String = when (status) {
    "READY" -> "已记录"
    "PENDING" -> "待整理"
    "FAILED" -> "整理失败"
    else -> status
}
