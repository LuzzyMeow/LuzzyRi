package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.uuid.Uuid

@Serializable
private data class RpHubPresetSource(
    val name: String,
    val role: String,
    val content: String,
)

/**
 * RP-Hub 内置预设的逐字镜像（来源：STA1N156/RP-Hub，commit 639b1309a381e2d486bdd7cf0e14a1c89bb279f7）。
 * 静态正文以压缩 JSON 保存，避免转义或行尾变化；动态 COT 由 [buildCotPresetContent] 复刻上游实现。
 */
object LuzzyRpPresets {
    val core0Id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000001")
    val core1Id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000002")
    val core2Id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000003")
    val core3Id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000004")
    val core4Id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000005")
    val secondId: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000011")
    val thirdId: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000012")
    val antiRobberyId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000001")
    val antiRepeatId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000002")
    val timestampId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000003")
    val writingStyleId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000004")
    val nsfwId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000005")
    val lifelikeId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000006")
    val storyPanelsId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000007")
    val personalityCoreId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000008")
    val deUserCentricId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000009")
    val antiDeificationId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000010")
    val prohibitedId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000013")
    val cotId: Uuid = Uuid.parse("20000000-0000-4000-8000-000000000014")

    private val staticSources: List<RpHubPresetSource> by lazy {
        val compressed = Base64.getMimeDecoder().decode(STATIC_PRESETS_GZIP_BASE64)
        val bytes = GZIPInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }
        Json { ignoreUnknownKeys = true }.decodeFromString<List<RpHubPresetSource>>(bytes.toString(Charsets.UTF_8))
    }

    private val staticIds = listOf(
        core0Id, core1Id, core2Id, core3Id, core4Id,
        antiRobberyId, antiRepeatId, timestampId, writingStyleId, nsfwId,
        lifelikeId, storyPanelsId, personalityCoreId, deUserCentricId,
        antiDeificationId, thirdId, secondId, prohibitedId,
    )

    private fun roleOf(value: String): MessageRole = when (value.lowercase()) {
        "user" -> MessageRole.USER
        "assistant" -> MessageRole.ASSISTANT
        else -> MessageRole.SYSTEM
    }

    val all: List<PromptInjection.ModeInjection> by lazy {
        val static = staticSources.mapIndexed { index, source ->
            val id = staticIds[index]
            val coreIndex = index.takeIf { it <= 4 }
            val priority = when (coreIndex) {
                0 -> 1000
                1 -> 990
                2 -> 980
                3 -> 970
                4 -> 960
                else -> 950 - (index - 5)
            }
            val position = if (coreIndex in 1..4) InjectionPosition.TOP_OF_CHAT else InjectionPosition.AFTER_SYSTEM_PROMPT
            val enabled = id != thirdId
            preset(
                id = id,
                name = source.name,
                role = roleOf(source.role),
                enabled = enabled,
                priority = priority,
                position = position,
                content = source.content,
            )
        }
        static + preset(
            id = cotId,
            name = "COT",
            role = MessageRole.SYSTEM,
            enabled = true,
            priority = 937,
            position = InjectionPosition.AFTER_SYSTEM_PROMPT,
            content = CONTENT_COT_DEFAULT,
        )
    }

    val allIds: Set<Uuid> by lazy { all.mapTo(linkedSetOf()) { it.id } }
    val defaultModeInjectionIds: Set<Uuid> by lazy { all.filter { it.enabled }.mapTo(linkedSetOf()) { it.id } }

    fun applyPerspective(
        presets: List<PromptInjection.ModeInjection>,
        perspective: NarrativePerspective,
    ): List<PromptInjection.ModeInjection> {
        val keepSecond = perspective == NarrativePerspective.SECOND_PERSON
        return presets.map { preset ->
            when (preset.id) {
                secondId -> preset.copy(enabled = keepSecond)
                thirdId -> preset.copy(enabled = !keepSecond)
                else -> preset
            }
        }
    }

    fun buildCotPresetContent(
        memoryEnabled: Boolean = false,
        uiTemplateAnalysisEnabled: Boolean = false,
        storyPanelsEnabled: Boolean = false,
        useThinkingOpening: Boolean = false,
        prefillPhase: Int = 0,
        prefillEnabled: Boolean = false,
        prefillBaseContent: String = "",
        memoryCitationEnabled: Boolean = true,
    ): String {
        val analysisTag = if (useThinkingOpening) "thinking" else "cot"
        val memoryFragmentSection = if (memoryEnabled) {
            "\n[记忆整理]\n" +
                "- 整理当前提供的总结记忆、召回记忆或已经确认的具体事实，直接落到时间、人物、关系、行动结果、物品状态和未解事件上，理清时间线与剧情发展脉络；旧记忆不得当作当前现场，不要复述处理步骤。\n" +
                if (memoryCitationEnabled) MEMORY_CITATION_COT_LINE + "\n" else ""
        } else ""
        val uiTemplateAnalysisSection = if (uiTemplateAnalysisEnabled) {
            "\n[变量更新分析]\n" +
                "依据本轮规划的剧情结果，逐项检查系统提供的当前变量，只记录确实需要变化的字段、新值和依据。最终变量块按系统格式放在正文结束后。\n"
        } else ""
        if (prefillPhase != 0) {
            val prefillMemorySection = if (memoryEnabled) {
                "[记忆整理]\n上条消息本身没有提供可核对的剧情记忆，本轮没有新增记忆事实。"
            } else ""
            val prefillVariableSection = if (uiTemplateAnalysisEnabled) {
                "[变量更新分析]\n这两条预注入消息只是在确认输出流程，没有发生剧情变化，因此没有变量需要更新。"
            } else ""
            val prefillSections = buildList {
                if (prefillMemorySection.isNotEmpty()) add(prefillMemorySection)
                add(if (prefillPhase == 1) "[情景意图分析]\n用户这次没有给剧情，而是要求我先分析续写难点。也就是说，本轮要回答的是“怎样避免写偏”，不是开始编造角色和场景。" else "[情景意图分析]\n用户已经把任务从“分析难点”切换成“直接续写”。前面的准备到此结束，下一步应读取后续设定和历史，从最后一个真实事件接着写。")
                add(if (prefillPhase == 1) "[设定分析]\n当前还没有角色卡、世界书、历史或现场信息，所以没有人物动机可以判断；只能确认后续必须等这些资料出现，不能拿通用人设代替。" else "[设定分析]\n真正的角色动机和现场状态要从后续角色卡、世界书、历史和用户输入中确定；现在只能先把“直接续写”作为输出方向，不能提前替角色做决定。")
                add(if (prefillPhase == 1) "[信息边界]\n目前唯一确定的事实是用户要求先做困难分析；人物、地点、关系和事件结果都还没有来源，不能把它们写成已经发生。" else "[信息边界]\n目前能确定的是用户要求开始续写，具体剧情事实仍要以随后提供的上下文为准；用户没有写出的台词、决定和内心不能被我补出来。")
                add(if (prefillPhase == 1) "[剧情规划]\n本轮只需确认几个会直接影响续写的难点：从长上下文找出关键事实、保持角色连续、分清谁知道什么。" else "[剧情规划]\n收到后续上下文后，先找出最近一个有效事件，再用对白或行动让局面产生变化。")
                if (prefillVariableSection.isNotEmpty()) add(prefillVariableSection)
                add(if (prefillPhase == 1) "[最终检查]\n这次回复应当是对困难的实际判断，不是把规则再抄一遍；不生成虚构正文，保留后续续写需要的上下文。" else "[最终检查]\n确认后续正文有明确承接点，没有替用户行动，也没有把准备说明混进剧情；按<writing_style>完成检查后直接续写。")
            }
            val baseContent = baseContentWithoutAnalysisTags(prefillBaseContent).trimStart()
            if (!prefillEnabled) return baseContent
            return "<$analysisTag>\n${prefillSections.joinToString("\n\n")}\n</$analysisTag>\n$baseContent"
        }
        val openingInstruction = buildAnalysisTagInstruction(
            tag = analysisTag,
            memoryEnabled = memoryEnabled,
            uiTemplateEnabled = uiTemplateAnalysisEnabled,
            suffix = "只完成必要判断，不在其中试写或复述正文，并严格按以下顺序进行，不得省略任何内容：",
        )
        val closingInstruction = "\n最后输出</$analysisTag>闭合标签后再进行正式的输出。"
        return """<thinking_protocol>
${openingInstruction}
${memoryFragmentSection}
[情景意图分析]
- 现场：确认此刻的时间、地点、在场人物和最后发生的事件，按正确顺序理清相关历史，以及仍在延续的关系和情绪。
- 输入：完整承接 {{user}} 已明确给出的言行，分析其中的情绪、潜台词和真实需求，不擅自解释或补全其意图。

[设定分析]
结合角色设定、世界观和当前处境，判断相关角色此刻最合理的动机、边界和反应方式，以及环境会给行动带来的具体影响。

[信息边界]
- 分别确认各角色此刻掌握的信息及其来源，区分亲历、被告知、合理推断与未知。
- 未在场事件、他人内心、旁白信息、隐藏设定及仅向其他角色展示的内容，未经观察或传递不得知晓；推断只能作为人物判断，不得写成已确认事实，角色之间不得自动共享认知。

[剧情规划]
- 焦点：选出本轮最有因果作用的角色、群体或事件，不把 {{user}} 默认当成主角或叙事中心。
- 推进：确定通过哪些对白、选择、行动结果或关系反应让局面发生变化，以及是否需要停在等待 {{user}} 回应的位置。
- 规则：当前剧情已经进入或正在明确推进NSFW内容时应用<nsfw_rules>，否则忽略。${if (storyPanelsEnabled) "\n- 面板：判断本轮哪些信息值得通过剧情UI面板展示，明确面板内容、插入位置及设计样式；有展示价值时积极安排，不复述正文或照搬上轮面板。" else ""}
${uiTemplateAnalysisSection}
[最终检查]
确认人物没有失真或越过认知边界、剧情因果成立、没有替 {{user}} 补写言行，再按<writing_style>做最终检查。
${closingInstruction}
</thinking_protocol>""".replace(Regex("\\n{3,}"), "\n\n")
    }

    private fun buildAnalysisTagInstruction(
        tag: String,
        memoryEnabled: Boolean,
        uiTemplateEnabled: Boolean,
        suffix: String,
    ): String {
        val labels = listOf(
            if (memoryEnabled) "[记忆整理]" else "",
            "[情景意图分析]",
            "[设定分析]",
            "[信息边界]",
            "[剧情规划]",
            if (uiTemplateEnabled) "[变量更新分析]" else "",
            "[最终检查]",
        ).filter { it.isNotEmpty() }.joinToString("/")
        val languageInstruction = if (tag == "thinking") "使用中文" else ""
        return "在<$tag>标签中${languageInstruction}输出包含${labels}的完整的本轮分析，$suffix"
    }

    private fun baseContentWithoutAnalysisTags(value: String): String =
        Regex("""<(thinking|think|cot)>[\s\S]*?</\s*\1\s*>\s*""", RegexOption.IGNORE_CASE).replace(value, "")

    private fun preset(
        id: Uuid,
        name: String,
        role: MessageRole,
        enabled: Boolean,
        priority: Int,
        position: InjectionPosition,
        content: String,
    ) = PromptInjection.ModeInjection(
        id = id,
        name = name,
        enabled = enabled,
        priority = priority,
        position = position,
        content = content,
        role = role,
    )

    private const val MEMORY_CITATION_COT_LINE =
        "- 主动找出本轮能承接的记忆并记下编号（如 M12），写到对应剧情时在句末标注，每个编号只标一次，不要漏标。"

    private val CONTENT_COT_DEFAULT: String = String(
        Base64.getMimeDecoder().decode("""
PHRoaW5raW5nX3Byb3RvY29sPgrlnKg8Y290Puagh+etvuS4rei+k+WHuuWMheWQq1vmg4Xmma/mhI/lm77liIbmnpBdL1vorr7l
rprliIbmnpBdL1vkv6Hmga/ovrnnlYxdL1vliafmg4Xop4TliJJdL1vmnIDnu4jmo4Dmn6Vd55qE5a6M5pW055qE5pys6L2u5YiG
5p6Q77yM5Y+q5a6M5oiQ5b+F6KaB5Yik5pat77yM5LiN5Zyo5YW25Lit6K+V5YaZ5oiW5aSN6L+w5q2j5paH77yM5bm25Lil5qC8
5oyJ5Lul5LiL6aG65bqP6L+b6KGM77yM5LiN5b6X55yB55Wl5Lu75L2V5YaF5a6577yaCgpb5oOF5pmv5oSP5Zu+5YiG5p6QXQot
IOeOsOWcuu+8muehruiupOatpOWIu+eahOaXtumXtOOAgeWcsOeCueOAgeWcqOWcuuS6uueJqeWSjOacgOWQjuWPkeeUn+eahOS6
i+S7tu+8jOaMieato+ehrumhuuW6j+eQhua4heebuOWFs+WOhuWPsu+8jOS7peWPiuS7jeWcqOW7tue7reeahOWFs+ezu+WSjOaD
hee7quOAggotIOi+k+WFpe+8muWujOaVtOaJv+aOpSB7e3VzZXJ9fSDlt7LmmI7noa7nu5nlh7rnmoToqIDooYzvvIzliIbmnpDl
hbbkuK3nmoTmg4Xnu6rjgIHmvZzlj7Dor43lkoznnJ/lrp7pnIDmsYLvvIzkuI3mk4Xoh6rop6Pph4rmiJbooaXlhajlhbbmhI/l
m77jgIIKClvorr7lrprliIbmnpBdCue7k+WQiOinkuiJsuiuvuWumuOAgeS4lueVjOinguWSjOW9k+WJjeWkhOWig++8jOWIpOaW
reebuOWFs+inkuiJsuatpOWIu+acgOWQiOeQhueahOWKqOacuuOAgei+ueeVjOWSjOWPjeW6lOaWueW8j++8jOS7peWPiueOr+Wi
g+S8mue7meihjOWKqOW4puadpeeahOWFt+S9k+W9seWTjeOAggoKW+S/oeaBr+i+ueeVjF0KLSDliIbliKvnoa7orqTlkITop5Lo
ibLmraTliLvmjozmj6HnmoTkv6Hmga/lj4rlhbbmnaXmupDvvIzljLrliIbkurLljobjgIHooqvlkYrnn6XjgIHlkIjnkIbmjqjm
lq3kuI7mnKrnn6XjgIIKLSDmnKrlnKjlnLrkuovku7bjgIHku5bkurrlhoXlv4PjgIHml4Hnmb3kv6Hmga/jgIHpmpDol4/orr7l
rprlj4rku4XlkJHlhbbku5bop5LoibLlsZXnpLrnmoTlhoXlrrnvvIzmnKrnu4/op4Llr5/miJbkvKDpgJLkuI3lvpfnn6XmmZPv
vJvmjqjmlq3lj6rog73kvZzkuLrkurrnianliKTmlq3vvIzkuI3lvpflhpnmiJDlt7Lnoa7orqTkuovlrp7vvIzop5LoibLkuYvp
l7TkuI3lvpfoh6rliqjlhbHkuqvorqTnn6XjgIIKClvliafmg4Xop4TliJJdCi0g54Sm54K577ya6YCJ5Ye65pys6L2u5pyA5pyJ
5Zug5p6c5L2c55So55qE6KeS6Imy44CB576k5L2T5oiW5LqL5Lu277yM5LiN5oqKIHt7dXNlcn19IOm7mOiupOW9k+aIkOS4u+in
kuaIluWPmeS6i+S4reW/g+OAggotIOaOqOi/m++8muehruWumumAmui/h+WTquS6m+WvueeZveOAgemAieaLqeOAgeihjOWKqOe7
k+aenOaIluWFs+ezu+WPjeW6lOiuqeWxgOmdouWPkeeUn+WPmOWMlu+8jOS7peWPiuaYr+WQpumcgOimgeWBnOWcqOetieW+hSB7
e3VzZXJ9fSDlm57lupTnmoTkvY3nva7jgIIKLSDop4TliJnvvJrlvZPliY3liafmg4Xlt7Lnu4/ov5vlhaXmiJbmraPlnKjmmI7n
oa7mjqjov5tOU0ZX5YaF5a655pe25bqU55SoPG5zZndfcnVsZXM+77yM5ZCm5YiZ5b+955Wl44CCCgpb5pyA57uI5qOA5p+lXQrn
oa7orqTkurrnianmsqHmnInlpLHnnJ/miJbotorov4forqTnn6XovrnnlYzjgIHliafmg4Xlm6DmnpzmiJDnq4vjgIHmsqHmnInm
m78ge3t1c2VyfX0g6KGl5YaZ6KiA6KGM77yM5YaN5oyJPHdyaXRpbmdfc3R5bGU+5YGa5pyA57uI5qOA5p+l44CCCgrmnIDlkI7o
vpPlh7o8L2NvdD7pl63lkIjmoIfnrb7lkI7lho3ov5vooYzmraPlvI/nmoTovpPlh7rjgIIKPC90aGlua2luZ19wcm90b2NvbD4=
"""),
        Charsets.UTF_8,
    )

    private const val STATIC_PRESETS_GZIP_BASE64 = """
H4sIAAAAAAAACt18e28iWZbnVwlla9VSyZn16Jmd3VKrpVbPTk+pn9tdpVaps1Ui7cg0Uxg8gDMru1US2OZpILCNwbxssMHgF2Cb
NG+Q9qNUxr0R8Vd+hdU550YQuKqrWlrtPyOVsiAccePec8/jd37nXP78t0dux5r86ONHWqVr5NOPlh55PS747nvt88trj5YeLXvc
ftntf/Txox9Jf/C45HWX47X0G8+K/NT91P25Z0NyeGVp2eH1vna6X0ieDb/kcEse9wsPfH3uXPY7PW6HS3rldfrhit/h+/KJ9PNl
v+TwSQ7J5/d4X/tll0v2Sg73iuQVb5C9ktfhX5W9kn/V4ZYc0n9uyD4Y6rHD7Xsle2Eoh8/n9Pkdbv+StOxZeXBl3etZ2Vj2S2sO
t+OF7F2SPF7JK790yq9k7xPpT6uyGFyWlje8Xtntl9Y8K7JLWvasyT7pudezJv3K6fUsSb/Y8Po83iXpFy7Hxoq8JP3y958uSb+U
15xu55L0v1/J7iXpV841J77A4X4teXDgdZfD/9zjXYOJOD2w9r/K+DZzgSQIkOGPfiT9wuOVpU8dvi/h+2PpFw6v/HzD5XoteWXH
Csrlucfl8ryi+a46vI5lv+wFqa/4lqRXHq9rRXrm8Xy5JG34ZK/kdMOrHSAuEI37pez14Tdp1YkCX8IxzYX7lmW3/ARf7HH7ne4N
mineKa04vfKy3wWPrLx0uJdBzE4/rGrN4XW6Xkv+Va9n48WqtOJ0uDwvNuQlaUVedvqcHrcPX+6T/3NDdi/LPsnzXHKgOvjo/W75
lX2qOINfOl/aVuiTnO4VeV12r8A812WvD3TJ6XfKviVpzeN3vnSI8dbkNY8XL8PIzzwb7hWH+O4DKbqkddmz7pKlV54N14q06ngp
P5H+1SO5PaAiX+KK16RnMvxBcjnhgsfj8klr8vKqw+1cdsBuLGi50+3zezdoPTj138832u3weh1+XApJ1Ol/bb3O8cy7se53vZZ8
fnkdhvI5V+wS93sk+at1l8PplrwbLljCuteztu73LUlklJJP9oMt+VDn4EFU3R/7JCfICd4l9Op3G/71DT8p1W/EKqXnTrBHr7zu
em3bRnr3utfjmwvmmfzC6ZZeOf2r0vqq1+GTfZJvY3kVRPr00SfShntF9oK5rSw9fSQ9ffS7Lx2v6dPPfeAEfv4JfPN4paeP/l32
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
zvAd8+jxdxnNo6//8n8BIF0kvrpcAAA=
"""
}

object LuzzyPresetRules {
    private val legacyRemovedIds = setOf(
        Uuid.parse("10000000-0000-4000-8000-000000000010"),
        Uuid.parse("10000000-0000-4000-8000-000000000013"),
        Uuid.parse("10000000-0000-4000-8000-000000000014"),
        Uuid.parse("10000000-0000-4000-8000-000000000020"),
        Uuid.parse("10000000-0000-4000-8000-000000000030"),
    )

    /** 旧版自动绑定整套预设的集合；会话快照仍等于它时跟随角色迁移到新绑定。 */
    val legacyAutoBoundIds: Set<Uuid> = setOf(
        Uuid.parse("10000000-0000-4000-8000-000000000001"),
        Uuid.parse("10000000-0000-4000-8000-000000000002"),
        Uuid.parse("10000000-0000-4000-8000-000000000003"),
        Uuid.parse("10000000-0000-4000-8000-000000000004"),
        Uuid.parse("10000000-0000-4000-8000-000000000005"),
        Uuid.parse("10000000-0000-4000-8000-000000000010"),
        Uuid.parse("10000000-0000-4000-8000-000000000011"),
        Uuid.parse("10000000-0000-4000-8000-000000000012"),
        Uuid.parse("10000000-0000-4000-8000-000000000020"),
    )

    val legacyPresetIds: Set<Uuid> = legacyAutoBoundIds + legacyRemovedIds

    val hiddenInLists: Set<Uuid> by lazy {
        setOf(LuzzyRpPresets.secondId, LuzzyRpPresets.thirdId)
    }

    fun isRemoved(preset: PromptInjection.ModeInjection): Boolean {
        if (preset.id in legacyRemovedIds) return true
        val name = preset.name.trim().lowercase()
        if (name == "cot" && preset.id != LuzzyRpPresets.cotId) return true
        return "learning mode" in name || "学习模式" in name || "思维链" in name
    }

    fun ensurePerspectiveAwarePresets(
        presets: List<PromptInjection.ModeInjection>,
    ): List<PromptInjection.ModeInjection> {
        val missing = LuzzyRpPresets.all
            .filter { it.id in hiddenInLists && presets.none { preset -> preset.id == it.id } }
        return if (missing.isEmpty()) presets else presets + missing
    }

    fun visible(presets: List<PromptInjection.ModeInjection>): List<PromptInjection.ModeInjection> =
        presets.filterNot { it.id in hiddenInLists }
}
