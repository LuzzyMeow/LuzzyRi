package me.rerere.rikkahub.data.ai.dedup

import java.text.Normalizer
import kotlin.math.max

internal enum class RpTextRegionKind {
    NARRATIVE,
    DIALOGUE,
    FORMAT_BLOCK,
    METADATA,
}

internal enum class RpSentenceFunction(val displayName: String) {
    ENVIRONMENT("环境描写"),
    ACTION("角色动作"),
    DIALOGUE("对白"),
    PSYCHOLOGY("心理活动"),
    TRANSITION("过渡"),
    NARRATIVE("叙述"),
}

internal enum class RpSceneTag {
    INDOOR,
    OUTDOOR,
    BATTLE,
    DREAM,
    MEMORY,
    DAILY,
    REALITY,
    CHAPTER,
}

internal data class RpAnalyzedSentence(
    val raw: String,
    val normalized: String,
    val comparison: String,
    val kind: RpTextRegionKind,
    val function: RpSentenceFunction,
    val pattern: String,
    val actionVerbs: List<String>,
    val units: Int,
)

internal data class RpAnalyzedParagraph(
    val index: Int,
    val raw: String,
    val kind: RpTextRegionKind,
    val sentences: List<RpAnalyzedSentence>,
    val comparison: String,
    val normalized: String,
    val functionChain: String,
    val patternChain: String,
    val units: Int,
    val narrativeUnits: Int,
    val actions: List<String>,
)

internal data class RpAnalyzedText(
    val original: String,
    val paragraphs: List<RpAnalyzedParagraph>,
    val sentences: List<RpAnalyzedSentence>,
    val comparison: String,
    val normalized: String,
    val units: Int,
    val narrativeUnits: Int,
    val actionChain: List<String>,
    val paragraphFunctions: List<String>,
    val paragraphPatterns: List<String>,
    val sentenceFunctions: List<String>,
    val sentencePatterns: List<String>,
    val sceneTags: Set<RpSceneTag>,
    val formatBlockCount: Int,
    val metadataLineCount: Int,
) {
    val hasUsableNarrative: Boolean
        get() = comparison.isNotBlank()

    val isShort: Boolean
        get() = units < RP_DEDUP_SHORT_UNITS

    val isLong: Boolean
        get() = units >= RP_DEDUP_LONG_UNITS || paragraphs.size >= 4
}

internal data class RpTextAnalysisContext(
    val entities: List<String>,
    val exemption: RpDedupExemption,
    val userSceneTags: Set<RpSceneTag>,
)

internal object RpDedupTextAnalysis {
    private val whitespace = Regex("\\s+")
    private val quoteRegex = Regex("[“\"「『]([^”\"」』]+)[”\"」』]")
    private val metadataPatterns = listOf(
        Regex("^\\s*[\\[【(（]?\\s*(时间|日期|回合|轮次|时间戳|系统|system|time|date|turn|round|timestamp)\\s*[:：\\]】)）]?", RegexOption.IGNORE_CASE),
        Regex("^\\s*\\[?\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}(?:[ T]\\d{1,2}:\\d{2})?"),
        Regex("^\\s*<(?:system|meta|time|turn|round)[^>]*>.*$", RegexOption.IGNORE_CASE),
        Regex("^\\s*【(?:系统|时间|日期|回合|轮次)[^】]*】.*$"),
    )
    private val formatHeaderPattern = Regex(
        "^\\s*[\\[【(（]?\\s*(状态|状态栏|物品|物品栏|背包|装备|属性|数值|面板|技能|地点|位置|金钱|货币|好感|任务|目标|生命|法力|理智|HP|MP|SP|SAN)\\s*(?:栏|面板)?\\s*[\\]】)）]?\\s*[:：]?",
        RegexOption.IGNORE_CASE,
    )
    private val formatKeyPattern = Regex(
        "^\\s*(?:[-*•]\\s*)?(?:HP|MP|SP|SAN|生命|法力|体力|理智|金钱|金币|货币|地点|位置|状态|物品|背包|装备|技能|等级|好感度|时间|天气|任务|目标|坐标)\\s*[:：]",
        RegexOption.IGNORE_CASE,
    )
    private val tableRowPattern = Regex("^\\s*\\|.*\\|\\s*$")
    private val markdownFencePattern = Regex("^\\s*```")
    private val speakerLabelPattern = Regex("(?m)^\\s*([\\p{IsHan}]{2,4})\\s*[：:]")
    private val quotedProtectedPattern = Regex(
        "(?:保留|重复|原句|原话|台词|口令|暗号|名称|名字|叫)\\s*[：:]?\\s*[“\"「『]([^”\"」』]{1,24})[”\"」』]",
    )
    private val namedProperPattern = Regex(
        "([\\p{IsHan}]{1,4}(?:城|山|国|宗|门|派|殿|阁|院|塔|岛|海|河|村|镇|街|巷|宫|府|楼|店|馆|会|团|族|盟|学院|大学))",
    )
    private val nameBeforeVerbPattern = Regex(
        "([\\p{IsHan}]{2,3})(?:微微|轻轻|缓缓|慢慢|猛地|突然|下意识|抬手|伸手|抬头|低头|转身|看向|望向|握住|推开|走进|站在|坐在|拿起|放下)",
    )
    private val latinProperPattern = Regex("\\b[A-Z][A-Za-z0-9_-]{2,}\\b")
    private val entityStopWords = setOf(
        "我们", "你们", "他们", "她们", "它们", "这个", "那个", "这些", "那些", "自己", "这里", "那里",
        "什么", "怎么", "因为", "所以", "但是", "然后", "已经", "现在", "刚才", "此时", "这时", "今天",
        "明天", "昨天", "可以", "不能", "没有", "不是", "就是", "还是", "只是", "不过", "如果", "虽然",
        "旁边", "前面", "后面", "里面", "外面", "上面", "下面", "房间", "门口", "窗外", "远处",
    )
    private val stopChars = "的了着过是在和与就都也又还而却但把被让给向从对于为以之其这那一个我们你们他她它们".toSet()

    private val dialogueIntentPatterns = listOf(
        RpDedupIntent.QUOTE to listOf(
            "引用上一轮", "引用刚才", "重复这句", "重复那句话", "保持原句", "原话", "原句", "引用原文",
            "重复上一", "重复你上一", "照抄上一", "原样输出", "保持每句", "每句都相同", "每句保持一致",
            "段落顺序不变", "quote the previous", "say that again", "repeat that line",
            "repeat your previous", "repeat the previous reply", "copy your previous", "same reply",
            "keep every sentence", "keep all sentences", "keep the same sentence", "keep the same paragraph",
        ),
        RpDedupIntent.RECAP to listOf(
            "复述", "概括刚才", "总结刚才", "回顾刚才", "回忆刚才", "recap", "summarize the previous",
            "再写一次刚才", "write the same scene again", "same scene again", "repeat the scene",
        ),
        RpDedupIntent.REWRITE to listOf(
            "改写上一", "改写刚才", "重写上一", "重写刚才", "润色上一", "rewrite the previous", "paraphrase the previous",
        ),
        RpDedupIntent.IMITATE to listOf(
            "仿写", "模仿上一", "模仿这段", "imitate the previous", "in the style of the previous",
            "保持相同句式", "保持上一轮结构", "same structure", "same sentence order",
        ),
        RpDedupIntent.FORMAT_OUTPUT to listOf(
            "按指定格式", "按照指定格式", "按以下格式", "输出格式", "格式重排", "状态栏格式", "表格格式",
            "format the previous", "reformat as",
        ),
    )
    private val literaryExplicitMarkers = listOf(
        "允许重复意象", "可以重复意象", "采用循环句式", "使用循环句式", "本轮进行复述",
        "保持原句作为文学效果", "保持原句", "允许重复", "重复意象",
        "repeat imagery", "loop syntax", "keep the original line",
    )
    private val literaryContextCues = listOf(
        "梦境", "梦里", "梦中", "回忆", "仪式", "咒语", "时间循环", "恐怖循环", "世界重置", "执念",
        "故意模仿", "循环句式", "反复意象", "time loop", "dream sequence", "ritual", "incantation",
    )

    private val completionMarkers = listOf(
        "已经", "已完成", "完成", "结束", "解决", "确认", "得知", "到达", "离开", "打开", "关闭",
        "说完", "做完", "处理完", "拿到", "找到", "明白", "知道", "答应", "拒绝", "决定",
    )
    private val explanationCues = listOf(
        "也就是说", "换句话说", "这意味着", "原来", "其实", "正如", "这说明", "解释", "说明", "毕竟",
        "之所以", "也就是说", "换言之", "也就是说", "也就是说",
    )
    private val environmentCues = listOf(
        "天空", "夜空", "夜色", "月光", "阳光", "灯光", "光线", "光芒", "风", "雨", "雪", "雾", "云",
        "空气", "气味", "气息", "味道", "声音", "声响", "远处", "四周", "周围", "窗外", "房间", "屋内",
        "街道", "走廊", "大厅", "森林", "山", "水", "火", "烟", "尘", "影", "冷", "暖", "寂静", "喧嚣",
        "阴影", "墙壁", "地板", "天空", "余晖", "暮色", "晨光", "夜色", "灯光",
    )
    private val psychologyCues = listOf(
        "心想", "心里", "心中", "内心", "意识到", "明白", "觉得", "感到", "似乎", "仿佛", "希望",
        "害怕", "担心", "犹豫", "决定", "回想", "记忆", "思绪", "情绪", "念头", "暗自", "默默", "不禁",
        "疑惑", "不安", "紧张", "松了口气", "遗憾", "期待", "意识到", "心里想",
    )
    private val transitionCues = listOf(
        "随后", "然后", "片刻", "不久", "一会", "这时", "此时", "下一刻", "转眼", "终于", "半晌", "良久",
    )

    private val actions: List<Pair<String, String>> = listOf(
        "抬起头来" to "lift_head", "抬起视线" to "lift_head", "抬起目光" to "lift_head",
        "抬起头" to "lift_head", "抬起眼" to "lift_gaze",
        "抬起手" to "reach", "垂下眼" to "lower_head",
        "转过身" to "turn_around", "回头看" to "look_back", "看了一眼" to "look",
        "抬头" to "lift_head", "低头" to "lower_head", "转头" to "turn_head", "转身" to "turn_around",
        "回头" to "look_back", "侧身" to "lean_side", "俯身" to "bend_down", "弯腰" to "bow",
        "起身" to "stand_up", "站起" to "stand_up", "坐下" to "sit_down", "站定" to "stand",
        "看向" to "look_at", "望向" to "look_at", "注视" to "stare", "盯着" to "stare",
        "凝视" to "gaze", "打量" to "scan", "扫视" to "scan", "环顾" to "glance",
        "看去" to "look", "看着" to "look",
        "走近" to "approach", "靠近" to "approach", "走向" to "walk_to", "迈步" to "step",
        "走到" to "walk_to", "走进" to "enter", "进入" to "enter", "走出" to "leave", "离开" to "leave",
        "退后" to "retreat", "后退" to "retreat", "跑向" to "run", "冲出" to "rush", "跳起" to "jump",
        "爬上" to "climb",
        "伸手" to "reach", "探手" to "reach", "抬手" to "reach", "握住" to "grip", "握紧" to "grip",
        "抓住" to "grab", "拿起" to "pick_up", "放下" to "put_down", "收回" to "withdraw",
        "松开" to "release", "推开" to "push_open", "拉开" to "pull_open", "打开" to "open",
        "关上" to "close", "拧动" to "twist", "转动" to "rotate", "按下" to "press", "拔出" to "draw",
        "收起" to "put_away", "递出" to "hand_over", "接过" to "take_over", "抚摸" to "touch",
        "触碰" to "touch", "拍了拍" to "pat", "拍着" to "pat", "敲了" to "knock", "敲着" to "knock",
        "叩着" to "knock",
        "推门" to "push", "开门" to "open", "关门" to "close", "进门" to "enter", "出门" to "leave",
        "停顿" to "pause", "停下" to "pause", "停住" to "pause", "驻足" to "pause",
        "点头" to "nod", "摇头" to "shake_head",
        "微笑" to "smile", "笑" to "laugh", "皱眉" to "frown", "叹气" to "sigh", "呼吸" to "breathe",
        "开口" to "speak", "说道" to "say", "低声说" to "whisper", "轻声说" to "whisper",
        "问道" to "ask", "回答" to "answer", "喊道" to "shout", "低声" to "whisper", "沉默" to "silence",
        "挥动" to "slash", "挥出" to "slash", "劈下" to "slash", "刺向" to "stab", "闪避" to "dodge",
        "格挡" to "block",
        "攻击" to "attack", "施法" to "cast", "吟唱" to "chant",
    ).distinctBy { it.first }.sortedByDescending { it.first.length }
    private val actionLookup = actions.toMap()
    private val actionPattern = Regex(actions.joinToString("|") { Regex.escape(it.first) })
    private val actionLabels = mapOf(
        "lift_head" to "抬头",
        "lift_gaze" to "抬眼",
        "lower_head" to "低头",
        "turn_around" to "转身",
        "turn_head" to "转头",
        "look_back" to "回头",
        "lean_side" to "侧身",
        "bend_down" to "俯身",
        "bow" to "弯腰",
        "stand_up" to "起身",
        "sit_down" to "坐下",
        "stand" to "站定",
        "look_at" to "看向",
        "stare" to "注视",
        "gaze" to "凝视",
        "scan" to "扫视",
        "glance" to "环顾",
        "look" to "看",
        "approach" to "走近",
        "walk_to" to "走向",
        "step" to "迈步",
        "enter" to "进入",
        "leave" to "离开",
        "retreat" to "后退",
        "run" to "跑",
        "rush" to "冲",
        "jump" to "跳",
        "climb" to "爬",
        "reach" to "伸手",
        "grip" to "握住",
        "grab" to "抓住",
        "pick_up" to "拿起",
        "put_down" to "放下",
        "withdraw" to "收回",
        "release" to "松开",
        "push_open" to "推开",
        "pull_open" to "拉开",
        "open" to "打开",
        "close" to "关上",
        "twist" to "拧动",
        "rotate" to "转动",
        "press" to "按下",
        "draw" to "拔出",
        "put_away" to "收起",
        "hand_over" to "递出",
        "take_over" to "接过",
        "touch" to "触碰",
        "pat" to "拍",
        "knock" to "敲",
        "push" to "推",
        "pause" to "停顿",
        "stop" to "停下",
        "nod" to "点头",
        "shake_head" to "摇头",
        "smile" to "微笑",
        "laugh" to "笑",
        "frown" to "皱眉",
        "sigh" to "叹气",
        "breathe" to "呼吸",
        "speak" to "开口",
        "say" to "说",
        "ask" to "问",
        "answer" to "回答",
        "shout" to "喊",
        "whisper" to "低声",
        "silence" to "沉默",
        "slash" to "挥斩",
        "stab" to "刺",
        "dodge" to "闪避",
        "block" to "格挡",
        "attack" to "攻击",
        "cast" to "施法",
        "chant" to "吟唱",
    )

    private val scenePatterns: Map<RpSceneTag, List<String>> = mapOf(
        RpSceneTag.INDOOR to listOf("房间", "室内", "屋内", "客厅", "卧室", "走廊", "大厅", "办公室", "教室", "书房"),
        RpSceneTag.OUTDOOR to listOf("街道", "户外", "森林", "山上", "广场", "旷野", "海边", "田野", "小巷"),
        RpSceneTag.BATTLE to listOf("战斗", "攻击", "挥剑", "格挡", "敌人", "受伤", "鲜血", "枪声", "爆炸", "法术", "搏斗"),
        RpSceneTag.DREAM to listOf("梦境", "梦里", "梦中", "噩梦", "幻觉"),
        RpSceneTag.MEMORY to listOf("回忆", "记忆", "往事", "曾经", "回想"),
        RpSceneTag.DAILY to listOf("日常", "早餐", "喝茶", "闲聊", "散步", "午后的"),
        RpSceneTag.REALITY to listOf("现实", "清醒", "真实世界"),
        RpSceneTag.CHAPTER to listOf("新章节", "下一章", "第一章", "第二章", "第三章", "幕间"),
    )
    private val explicitSceneChangeCues = listOf(
        "切换场景", "新章节", "下一章", "来到", "进入战斗", "梦境", "醒来", "现实世界", "时间循环", "世界重置",
    )

    fun buildContext(
        candidate: String,
        historyTexts: List<String>,
        userText: String,
    ): RpTextAnalysisContext {
        val allTexts = historyTexts + candidate
        val entities = extractEntities(allTexts, userText)
        return RpTextAnalysisContext(
            entities = entities,
            exemption = detectExemption(userText),
            userSceneTags = detectSceneTags(userText),
        )
    }

    fun analyze(
        text: String,
        context: RpTextAnalysisContext,
    ): RpAnalyzedText {
        val paragraphs = mutableListOf<RpAnalyzedParagraph>()
        var formatBlockCount = 0
        var metadataLineCount = 0
        var inFormatBlock = false
        var fenceOpen = false
        val buffer = mutableListOf<String>()

        fun flushBuffer() {
            if (buffer.isEmpty()) return
            val raw = buffer.joinToString("\n").trim()
            buffer.clear()
            if (raw.isBlank()) return
            val sentences = extractParagraphSentences(raw, context.entities)
            if (sentences.isEmpty()) return
            val comparison = sentences.joinToString("") { it.comparison }
            val normalized = sentences.joinToString("") { it.normalized }
            val actions = sentences.flatMap { it.actionVerbs }.collapseConsecutive()
            val functionChain = sentences.map { it.function }
                .collapseConsecutive()
                .joinToString(">") { it.name }
            val patternChain = sentences.joinToString(">") { it.pattern }
            val units = sentences.sumOf { it.units }
            val kind = if (sentences.all { it.kind == RpTextRegionKind.DIALOGUE }) {
                RpTextRegionKind.DIALOGUE
            } else {
                RpTextRegionKind.NARRATIVE
            }
            paragraphs += RpAnalyzedParagraph(
                index = paragraphs.size,
                raw = raw,
                kind = kind,
                sentences = sentences,
                comparison = comparison,
                normalized = normalized,
                functionChain = functionChain,
                patternChain = patternChain,
                units = units,
                narrativeUnits = sentences.filter { it.kind == RpTextRegionKind.NARRATIVE }.sumOf { it.units },
                actions = actions,
            )
        }

        for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                flushBuffer()
                inFormatBlock = false
                continue
            }
            if (markdownFencePattern.matches(trimmed)) {
                fenceOpen = !fenceOpen
                flushBuffer()
                formatBlockCount += 1
                continue
            }
            if (fenceOpen) {
                formatBlockCount += 1
                continue
            }
            if (metadataPatterns.any { it.containsMatchIn(trimmed) }) {
                flushBuffer()
                metadataLineCount += 1
                continue
            }
            if (formatHeaderPattern.containsMatchIn(trimmed) && trimmed.length <= 80) {
                flushBuffer()
                inFormatBlock = true
                formatBlockCount += 1
                continue
            }
            if (inFormatBlock) {
                val looksLikeNarrative = !formatKeyPattern.containsMatchIn(trimmed) &&
                    !tableRowPattern.matches(trimmed) &&
                    (
                        trimmed.any { it in "。！？!?" } ||
                            countHan(trimmed) >= 22
                        )
                if (!looksLikeNarrative) {
                    formatBlockCount += 1
                    if (trimmed.endsWith("】") || trimmed.endsWith("]")) inFormatBlock = false
                    continue
                }
                inFormatBlock = false
            }
            if (formatKeyPattern.containsMatchIn(trimmed) || tableRowPattern.matches(trimmed)) {
                flushBuffer()
                formatBlockCount += 1
                continue
            }
            buffer += line
        }
        flushBuffer()

        val sentences = paragraphs.flatMap { it.sentences }
        val comparison = paragraphs.joinToString("") { it.comparison }
        val normalized = paragraphs.joinToString("") { it.normalized }
        val actionChain = sentences.flatMap { it.actionVerbs }.collapseConsecutive()
        return RpAnalyzedText(
            original = text,
            paragraphs = paragraphs,
            sentences = sentences,
            comparison = comparison,
            normalized = normalized,
            units = sentences.sumOf { it.units },
            narrativeUnits = sentences.filter { it.kind == RpTextRegionKind.NARRATIVE }.sumOf { it.units },
            actionChain = actionChain,
            paragraphFunctions = paragraphs.map { it.functionChain },
            paragraphPatterns = paragraphs.map { it.patternChain },
            sentenceFunctions = sentences.map { it.function.name },
            sentencePatterns = sentences.map { it.pattern },
            sceneTags = detectSceneTags(text),
            formatBlockCount = formatBlockCount,
            metadataLineCount = metadataLineCount,
        )
    }

    fun normalizeCompact(text: String): String = normalizeSpaced(text).filter { it != ' ' }

    fun normalizeSpaced(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        val builder = StringBuilder(normalized.length)
        var lastSpace = true
        for (char in normalized) {
            if (char.isLetterOrDigit()) {
                builder.append(char)
                lastSpace = false
            } else if (!lastSpace) {
                builder.append(' ')
                lastSpace = true
            }
        }
        return builder.toString().trim().replace(whitespace, " ")
    }

    fun removeEntities(compact: String, entities: List<String>): String {
        if (compact.isEmpty() || entities.isEmpty()) return compact
        var result = compact
        for (entity in entities) {
            if (entity.length >= 2) result = result.replace(entity, "")
        }
        return result
    }

    fun effectiveUnits(text: String): Int = countTextUnits(normalizeSpaced(text))

    fun extractActionVerbs(text: String): List<String> =
        actionPattern.findAll(text).mapNotNull { actionLookup[it.value] }.toList().collapseConsecutive()

    fun detectIntent(userText: String): RpDedupIntent {
        val normalized = userText.lowercase()
        for ((intent, patterns) in dialogueIntentPatterns) {
            if (patterns.any { normalized.contains(it.lowercase()) }) return intent
        }
        return RpDedupIntent.NORMAL_CONTINUATION
    }

    fun detectExemption(userText: String): RpDedupExemption {
        val normalized = userText.lowercase()
        val intent = detectIntent(userText)
        val explicitLiterary = literaryExplicitMarkers.firstOrNull { normalized.contains(it.lowercase()) }
        val contextLiterary = literaryContextCues.firstOrNull { normalized.contains(it.lowercase()) }
        return when (intent) {
            RpDedupIntent.RECAP, RpDedupIntent.QUOTE, RpDedupIntent.REWRITE,
            RpDedupIntent.FORMAT_OUTPUT ->
                RpDedupExemption(intent = intent, skip = true)

            RpDedupIntent.IMITATE ->
                RpDedupExemption(
                    intent = intent,
                    thresholdDelta = 0.20f,
                    disableStructureHardTriggers = true,
                    disableSemantic = true,
                )

            RpDedupIntent.NORMAL_CONTINUATION -> when {
                explicitLiterary != null && (
                    explicitLiterary.contains("保持原句") ||
                        explicitLiterary.contains("本轮进行复述") ||
                        explicitLiterary.contains("keep the original")
                    ) -> RpDedupExemption(skip = true, literaryMarker = explicitLiterary)

                explicitLiterary != null -> RpDedupExemption(
                    thresholdDelta = 0.15f,
                    disableStructureHardTriggers = true,
                    literaryMarker = explicitLiterary,
                )

                contextLiterary != null -> RpDedupExemption(
                    thresholdDelta = 0.08f,
                    literaryMarker = contextLiterary,
                )

                else -> RpDedupExemption()
            }
        }
    }

    fun detectSceneShift(
        previousAssistantText: String?,
        userText: String,
        candidateText: String,
    ): Boolean {
        if (previousAssistantText.isNullOrBlank()) return false
        val normalizedUser = userText.lowercase()
        if (explicitSceneChangeCues.any { normalizedUser.contains(it) }) return true
        val previous = detectSceneTags(previousAssistantText)
        val current = detectSceneTags(candidateText) + detectSceneTags(userText)
        if (previous.isEmpty() || current.isEmpty()) return false
        if (previous.intersect(current).isNotEmpty()) return false
        return current.any {
            it == RpSceneTag.BATTLE || it == RpSceneTag.DREAM || it == RpSceneTag.MEMORY ||
                it == RpSceneTag.OUTDOOR || it == RpSceneTag.REALITY || it == RpSceneTag.CHAPTER
        }
    }

    fun detectSceneTags(text: String): Set<RpSceneTag> = buildSet {
        val normalized = text.lowercase()
        for ((tag, cues) in scenePatterns) {
            if (cues.any { normalized.contains(it) }) add(tag)
        }
    }

    fun hasCompletionMarker(text: String): Boolean {
        val normalized = normalizeCompact(text)
        return completionMarkers.any { normalized.contains(normalizeCompact(it)) }
    }

    fun hasExplanationCue(text: String): Boolean {
        val normalized = normalizeCompact(text)
        return explanationCues.any { normalized.contains(normalizeCompact(it)) }
    }

    fun functionDisplayChain(signature: String): String =
        signature.split('>').mapNotNull { key ->
            RpSentenceFunction.entries.firstOrNull { it.name == key }?.displayName ?: key
        }.joinToString(" → ")

    fun actionDisplayChain(actions: List<String>): String =
        actions.map { actionLabels[it] ?: it }.joinToString(" → ")

    internal fun lexicalCounts(
        sentence: RpAnalyzedSentence,
    ): Map<String, Float> {
        val weight = if (sentence.kind == RpTextRegionKind.DIALOGUE) 0.65f else 1f
        return lexicalCounts(comparisonToSpaced(sentence.comparison), weight)
    }

    internal fun lexicalCounts(
        normalizedSpaced: String,
        weight: Float = 1f,
    ): Map<String, Float> {
        if (normalizedSpaced.isBlank()) return emptyMap()
        val counts = HashMap<String, Float>()
        val words = normalizedSpaced.split(' ').filter { it.isNotBlank() }
        for (word in words) {
            if (word.all { it in '\u4e00'..'\u9fff' }) {
                if (word.length == 1) {
                    val charWeight = if (word[0] in stopChars) 0.25f else 1f
                    counts.merge(word, weight * charWeight, Float::plus)
                } else {
                    for (index in 0 until word.length - 1) {
                        val gram = word.substring(index, index + 2)
                        val stopCount = gram.count { it in stopChars }
                        val gramWeight = when (stopCount) {
                            0 -> 1f
                            1 -> 0.75f
                            else -> 0.25f
                        }
                        counts.merge(gram, weight * gramWeight, Float::plus)
                    }
                }
            } else if (word.length >= 2 && word.any { it.isLetterOrDigit() }) {
                counts.merge("w:$word", weight * 1.2f, Float::plus)
            }
        }
        return counts
    }

    private fun comparisonToSpaced(comparison: String): String {
        if (comparison.isBlank()) return ""
        val builder = StringBuilder(comparison.length + 8)
        var previousHan = false
        for (char in comparison) {
            val isHan = char in '\u4e00'..'\u9fff'
            if (previousHan != isHan && builder.isNotEmpty() && builder.last() != ' ') {
                builder.append(' ')
            }
            builder.append(char)
            previousHan = isHan
        }
        return builder.toString()
    }

    private fun extractParagraphSentences(
        raw: String,
        entities: List<String>,
    ): List<RpAnalyzedSentence> {
        val segments = mutableListOf<Pair<RpTextRegionKind, String>>()
        var cursor = 0
        for (match in quoteRegex.findAll(raw)) {
            if (match.range.first > cursor) {
                segments += RpTextRegionKind.NARRATIVE to raw.substring(cursor, match.range.first)
            }
            segments += RpTextRegionKind.DIALOGUE to match.groupValues[1]
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) {
            segments += RpTextRegionKind.NARRATIVE to raw.substring(cursor)
        }
        if (segments.isEmpty()) {
            segments += RpTextRegionKind.NARRATIVE to raw
        }
        val result = mutableListOf<RpAnalyzedSentence>()
        for ((kind, segment) in segments) {
            for (piece in splitSentences(segment)) {
                val trimmed = piece.trim()
                if (trimmed.isBlank()) continue
                val normalized = normalizeCompact(trimmed)
                if (normalized.isBlank()) continue
                val comparison = removeEntities(normalized, entities)
                if (kind == RpTextRegionKind.NARRATIVE && comparison.isBlank() && normalized.isNotBlank()) {
                    // 整句只有专有名词时没有可比较内容，也没有动作信息；忽略它，避免实体本身触发重写。
                    continue
                }
                val actionVerbs = if (kind == RpTextRegionKind.DIALOGUE) {
                    emptyList()
                } else {
                    extractActionVerbs(trimmed)
                }
                val function = classifyFunction(trimmed, kind, actionVerbs)
                val pattern = buildPattern(trimmed, function, kind, actionVerbs)
                result += RpAnalyzedSentence(
                    raw = trimmed,
                    normalized = normalized,
                    comparison = comparison,
                    kind = kind,
                    function = function,
                    pattern = pattern,
                    actionVerbs = actionVerbs,
                    units = countTextUnits(normalizeSpaced(trimmed)),
                )
            }
        }
        return result
    }

    private fun splitSentences(segment: String): List<String> {
        val sentences = mutableListOf<String>()
        val current = StringBuilder()
        for (char in segment) {
            if (char == '\n' || char == '\r') {
                if (current.isNotBlank()) {
                    sentences += current.toString()
                    current.clear()
                }
                continue
            }
            current.append(char)
            if (char in "。！？!?；;…") {
                sentences += current.toString()
                current.clear()
            }
        }
        if (current.isNotBlank()) sentences += current.toString()
        return sentences
    }

    private fun classifyFunction(
        raw: String,
        kind: RpTextRegionKind,
        actionVerbs: List<String>,
    ): RpSentenceFunction {
        if (kind == RpTextRegionKind.DIALOGUE) return RpSentenceFunction.DIALOGUE
        if (environmentCues.any { raw.contains(it) }) return RpSentenceFunction.ENVIRONMENT
        if (psychologyCues.any { raw.contains(it) }) return RpSentenceFunction.PSYCHOLOGY
        if (actionVerbs.isNotEmpty()) return RpSentenceFunction.ACTION
        if (transitionCues.any { raw.contains(it) }) return RpSentenceFunction.TRANSITION
        return RpSentenceFunction.NARRATIVE
    }

    private fun buildPattern(
        raw: String,
        function: RpSentenceFunction,
        kind: RpTextRegionKind,
        actionVerbs: List<String>,
    ): String {
        val compactLength = normalizeCompact(raw).length
        val lengthBucket = when {
            compactLength <= 12 -> "S"
            compactLength <= 32 -> "M"
            else -> "L"
        }
        val clauseBucket = when {
            raw.count { it in "，,、；;" } == 0 -> "1"
            raw.count { it in "，,、；;" } == 1 -> "2"
            else -> "3"
        }
        val ending = raw.trimEnd().lastOrNull()
        val punctuation = when (ending) {
            '！', '!' -> "EX"
            '？', '?' -> "QU"
            '…' -> "EL"
            '；', ';' -> "SEMI"
            '。', '.' -> "PER"
            else -> "NONE"
        }
        val syntacticMarkers = "把被向对在着了过将给从而却但又便就"
            .filter { raw.contains(it) }
        val extras = buildList {
            if (environmentCues.any { raw.contains(it) }) add("ENV")
            if (psychologyCues.any { raw.contains(it) }) add("PSY")
            if (actionVerbs.isNotEmpty()) add("ACT")
            if (kind == RpTextRegionKind.DIALOGUE) add("DLG")
        }.joinToString("+")
        return "$function|$lengthBucket|$clauseBucket|$punctuation|$syntacticMarkers|$extras"
    }

    private fun countTextUnits(normalizedSpaced: String): Int {
        if (normalizedSpaced.isBlank()) return 0
        var total = 0
        for (word in normalizedSpaced.split(' ')) {
            if (word.isEmpty()) continue
            if (word.all { it in '\u4e00'..'\u9fff' }) {
                total += word.length
            } else {
                total += 1
            }
        }
        return total
    }

    private fun countHan(text: String): Int = text.count { it in '\u4e00'..'\u9fff' }

    private fun extractEntities(texts: List<String>, userText: String): List<String> {
        val found = LinkedHashSet<String>()
        for (match in quotedProtectedPattern.findAll(userText)) {
            addEntity(found, match.groupValues[1])
        }
        val combined = (texts + userText).joinToString("\n")
        for (match in speakerLabelPattern.findAll(combined)) {
            addEntity(found, match.groupValues[1])
        }
        for (match in namedProperPattern.findAll(combined)) {
            addEntity(found, match.groupValues[1])
        }
        for (match in nameBeforeVerbPattern.findAll(combined)) {
            addEntity(found, match.groupValues[1])
        }
        for (match in latinProperPattern.findAll(combined)) {
            addEntity(found, match.value)
        }
        return found.map { normalizeCompact(it) }
            .filter { it.length >= 2 }
            .distinct()
            .sortedByDescending { it.length }
    }

    private fun addEntity(target: MutableSet<String>, raw: String) {
        val candidate = raw.trim()
        if (candidate.length !in 2..24) return
        if (candidate in entityStopWords) return
        if (candidate.all { it in stopChars }) return
        target += candidate
    }

    private fun <T> List<T>.collapseConsecutive(): List<T> {
        if (size < 2) return this
        val result = ArrayList<T>(size)
        for (item in this) {
            if (result.lastOrNull() != item) result += item
        }
        return result
    }
}

internal fun List<String>.longestCommonSubsequenceLength(other: List<String>): Int {
    if (isEmpty() || other.isEmpty()) return 0
    val previous = IntArray(other.size + 1)
    val current = IntArray(other.size + 1)
    for (a in this) {
        for (j in other.indices) {
            current[j + 1] = if (a == other[j]) {
                previous[j] + 1
            } else {
                max(previous[j + 1], current[j])
            }
        }
        previous.indices.forEach { previous[it] = current[it] }
        current.fill(0)
    }
    return previous[other.size]
}
