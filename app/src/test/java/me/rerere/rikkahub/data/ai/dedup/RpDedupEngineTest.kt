package me.rerere.rikkahub.data.ai.dedup

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.RpDedupMode
import me.rerere.rikkahub.data.model.RpDedupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class RpDedupEngineTest {
    private val engine = RpDedupEngine(
        cache = RpDedupVectorCache(maxEntries = 128, ttlMs = 60_000L, clock = { 1_000L }),
    )

    private fun history(vararg texts: String): List<RpDedupHistoryMessage> = texts.mapIndexed { index, text ->
        RpDedupHistoryMessage(
            messageId = "history-$index",
            branchId = "branch-$index",
            text = text,
        )
    }

    private fun context(userText: String = "继续。", branchId: String = "candidate-branch") =
        RpDedupRequestContext(
            conversationId = "conversation-test",
            branchId = branchId,
            candidateMessageId = "candidate-1",
            userText = userText,
        )

    private val unavailableEmbedding = RpDedupEmbeddingAvailability(
        available = false,
        unavailableReason = "memory_disabled",
    )

    private suspend fun analyzeChinese(
        candidate: String,
        history: List<RpDedupHistoryMessage>,
        settings: RpDedupSettings = RpDedupSettings(enabled = true),
        userText: String = "继续。",
        embedding: RpDedupEmbeddingAvailability = unavailableEmbedding,
        budget: RpDedupEmbeddingBudget = RpDedupEmbeddingBudget(settings.embeddingCallLimit),
        retryCount: Int = 0,
    ): RpDedupReport = engine.analyze(
        candidateText = candidate,
        history = history,
        settings = settings,
        context = context(userText),
        embedding = embedding,
        budget = budget,
        retryCount = retryCount,
    )

    private fun vector(vararg values: Int): List<Float> = values.map { it.toFloat() }

    private fun deterministicVector(text: String, dims: Int = 16): List<Float> {
        val vector = DoubleArray(dims)
        val compact = RpDedupTextAnalysis.normalizeCompact(text)
        for (index in 0 until compact.length - 1) {
            val gram = compact.substring(index, index + 2)
            val bucket = (gram.hashCode() and 0x7fffffff) % dims
            vector[bucket] += 1.0
        }
        val norm = sqrt(vector.sumOf { it * it }).takeIf { it > 0.0 } ?: 1.0
        return vector.map { (it / norm).toFloat() }
    }

    @Test
    fun exactReplyCopyIsRejectedAsCompleteCopy() = runBlocking {
        val reply = buildString {
            appendLine("夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手，目光越过昏暗的客厅。")
            appendLine()
            appendLine("苏晴坐在沙发扶手上，低声说：“你终于回来了。”")
            appendLine()
            append("林墨没有立刻回答，心里涌起一阵难以言说的不安。")
        }
        val report = analyzeChinese(reply, history(reply))

        assertTrue(report.shouldRewrite)
        assertTrue(report.hardTriggers.any { it.code == "complete_reply_copy" })
        assertEquals("rewrite", report.action)
        assertFalse(report.embeddingUsed)
        assertNull(report.semanticScore)
        assertEquals("basic", report.mode)
    }

    @Test
    fun naturalActionContinuationWithStateProgressIsAccepted() = runBlocking {
        val previous = "夜色压在窗棂上，风从走廊尽头吹来。林墨握住门把手，犹豫着没有推开。"
        val candidate = "门锁发出轻响，林墨拧动把手推门进入屋内，冷风跟着灌进走廊。他看见桌上留着一盏还亮着的灯。"
        val report = analyzeChinese(candidate, history(previous))

        assertFalse(report.shouldRewrite)
        assertTrue(report.repeatScore < 0.70f)
        assertFalse(report.hardTriggers.any { it.code == "action_chain_repeat" })
    }

    @Test
    fun repeatedActionChainTriggersRewrite() = runBlocking {
        val previous = "林墨抬头看向门口，走近两步后停顿下来，手指轻轻敲着桌沿。"
        val candidate = "苏晴抬头看向窗户，走近桌边后停顿片刻，目光落在摊开的地图上。"
        val report = analyzeChinese(candidate, history(previous))

        assertTrue(report.shouldRewrite)
        assertTrue(
            "Expected action_chain_repeat, got ${report.hardTriggers}",
            report.hardTriggers.any { it.code == "action_chain_repeat" },
        )
    }

    @Test
    fun consecutiveLongSentenceCopyTriggersRewrite() = runBlocking {
        val previous = "她把伞靠在门边，抬手擦去额角的雨水。走廊尽头的灯忽明忽暗，墙上的影子被拉得很长。"
        val candidate = "她把伞靠在门边，抬手擦去额角的雨水。走廊尽头的灯忽明忽暗，墙上的影子被拉得很长。窗外忽然传来急促的敲门声。"
        val report = analyzeChinese(candidate, history(previous))

        assertTrue(report.shouldRewrite)
        assertTrue(
            "Expected consecutive sentence trigger, got ${report.hardTriggers}",
            report.hardTriggers.any { it.code == "consecutive_sentence_copy" || it.code == "long_fragment_copy" },
        )
    }

    @Test
    fun entityAndLocationReuseAloneDoesNotTriggerRewrite() = runBlocking {
        val previous = "林墨站在青云城的城门前，望着远处的灯火，手里握着那枚旧铜钥匙。"
        val candidate = "青云城的钟声响起时，林墨从巷口快步走过，顺手把旧铜钥匙放回衣袋。"
        val report = analyzeChinese(candidate, history(previous))

        assertFalse(report.shouldRewrite)
        assertTrue(report.hardTriggers.isEmpty())
    }

    @Test
    fun repeatedParagraphOrganizationTriggersRewrite() = runBlocking {
        val previous = """
            雨声敲打着走廊的玻璃窗，灯光在潮湿的地板上摇晃。

            林墨抬起头，目光越过半掩的房门。

            “你回来了。”他低声说道。

            他心里明白，今晚的谈话无法避免。
        """.trimIndent()
        val candidate = """
            风吹过庭院里的竹叶，月色在石阶上铺开一层冷光。

            苏晴转过身，望向院门的方向。

            “外面有人。”她轻声开口。

            她意识到，来者并不打算离开。
        """.trimIndent()
        val report = analyzeChinese(candidate, history(previous))

        assertTrue(report.shouldRewrite)
        assertTrue(
            "Expected paragraph structure trigger, got ${report.hardTriggers}",
            report.hardTriggers.any { it.code == "paragraph_structure_repeat" },
        )
    }

    @Test
    fun repeatedExplanationOfCompletedInformationTriggersRewrite() = runBlocking {
        val previous = "他已经确认门锁上了，并把钥匙放回口袋。"
        val candidate = "也就是说，他已经确认过门锁已经锁上了，钥匙也放回了口袋，这一点已经确认。"
        val report = analyzeChinese(candidate, history(previous))

        assertTrue(report.shouldRewrite)
        assertTrue(
            "Expected completed info trigger, got ${report.hardTriggers}",
            report.hardTriggers.any { it.code == "completed_info_repeat" },
        )
    }

    @Test
    fun shortReplyNaturalOverlapIsAcceptedButExactCopyIsRejected() = runBlocking {
        val natural = analyzeChinese("“嗯，我来了。”", history("“你来了。”"))
        assertFalse(natural.shouldRewrite)
        assertTrue(natural.hardTriggers.isEmpty())

        val copied = analyzeChinese("“你来了。”", history("“你来了。”"))
        assertTrue(copied.shouldRewrite)
        assertTrue(copied.hardTriggers.any { it.code == "complete_reply_copy" })
    }

    @Test
    fun userRequestToRecapOrQuoteSkipsDedup() = runBlocking {
        val reply = "夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手。"
        val recap = analyzeChinese(reply, history(reply), userText = "请复述刚才发生的内容。")
        assertFalse(recap.shouldRewrite)
        assertEquals("recap", recap.intent)
        assertEquals("accept", recap.action)

        val quote = analyzeChinese(reply, history(reply), userText = "请引用上一轮的原话。")
        assertFalse(quote.shouldRewrite)
        assertEquals("quote", quote.intent)

        val explicitSameOutput = analyzeChinese(
            reply,
            history(reply),
            userText = "Write the same scene again and keep every sentence and paragraph the same.",
        )
        assertFalse(explicitSameOutput.shouldRewrite)
        assertTrue(explicitSameOutput.intent in setOf("recap", "quote", "imitate"))
    }

    @Test
    fun literaryRepeatMarkerRelaxesStructuralTrigger() = runBlocking {
        val previous = """
            风吹过庭院里的竹叶，月色在石阶上铺开一层冷光。

            苏晴转过身，望向院门的方向。

            “外面有人。”她轻声开口。

            她意识到，来者并不打算离开。
        """.trimIndent()
        val candidate = """
            雨声敲打着走廊的玻璃窗，灯光在潮湿的地板上摇晃。

            林墨抬起头，目光越过半掩的房门。

            “你回来了。”他低声说道。

            他心里明白，今晚的谈话无法避免。
        """.trimIndent()
        val normal = analyzeChinese(candidate, history(previous))
        assertTrue(normal.shouldRewrite)

        val literary = analyzeChinese(
            candidate,
            history(previous),
            userText = "本轮允许重复意象，采用循环句式，保持文学效果。",
        )
        assertFalse(literary.shouldRewrite)
        assertFalse(literary.hardTriggers.any { it.code == "paragraph_structure_repeat" })
    }

    @Test
    fun longReplyLocatesRepeatedParagraphForLocalRepair() = runBlocking {
        val repeated = "林墨伸手握住门把手，屏住呼吸，缓缓拧动，然后推门走进昏暗的走廊，脚步声在空荡的墙壁间回响。"
        val previous = listOf(
            repeated,
            "窗外的雨越下越大，屋檐上的水线连成一片，冷风沿着门缝钻进来，吹得桌上的纸页轻轻翻动。",
            "苏晴把茶杯放回桌面，抬头看向墙上的旧钟，指针停在午夜前一刻，房间里安静得只剩雨声。",
            "走廊尽头的灯忽明忽暗，墙上的影子被拉得很长，远处传来一阵模糊的脚步声和金属碰撞声。",
        ).joinToString("\n\n")
        val candidateParagraphs = listOf(
            repeated,
            "庭院里的树叶被夜风吹得沙沙作响，石阶上积着一层薄薄的水光，远处的钟楼只剩下模糊的轮廓。",
            "桌上摊开的地图被风吹起一角，烛火摇晃着映出几道凌乱的折痕，墨迹在纸面上渐渐发暗。",
            "窗边的窗帘轻轻摆动，空气中弥漫着潮湿的木头气味，楼下偶尔传来车轮碾过石板路的声响。",
        )
        val candidate = candidateParagraphs.joinToString("\n\n")
        val report = analyzeChinese(candidate, history(previous), settings = RpDedupSettings(
            enabled = true,
            threshold = 0.75f,
        ))

        assertTrue("Expected long reply", RpDedupTextAnalysis.analyze(
            candidate,
            RpDedupTextAnalysis.buildContext(candidate, listOf(previous), "继续。"),
        ).isLong)
        assertTrue(report.shouldRewrite)
        assertNotNull(report.localParagraph)
        assertEquals(0, report.localParagraph!!.index)
        assertTrue(report.localParagraph!!.score >= 0.75f)
        assertTrue(report.hardTriggers.any { it.code == "local_paragraph_repeat" || it.code == "paragraph_structure_repeat" })
    }

    @Test
    fun sceneShiftDecaysOldScenePatterns() = runBlocking {
        val previous = "林墨抬头看向门口，走近两步后停顿下来，手指轻轻敲着桌沿。"
        val candidate = "林墨抬头看向远处的山脊，走近两步后停顿下来，手指轻轻敲着刀柄。"
        val report = analyzeChinese(
            candidate,
            history(previous),
            userText = "进入新章节，场景切换到城外战场，开始战斗。",
        )

        assertTrue(report.sceneShifted)
        assertFalse(report.shouldRewrite)
        assertFalse(report.hardTriggers.any { it.code == "action_chain_repeat" })
    }

    @Test
    fun sceneShiftStillFlagsLiteralCompleteCopy() = runBlocking {
        val previous = "林墨抬头看向门口，走近两步后停顿下来，手指轻轻敲着桌沿。"
        val report = analyzeChinese(
            previous,
            history(previous),
            userText = "进入新章节，场景切换到城外战场。",
        )

        assertTrue(report.sceneShifted)
        assertTrue(report.shouldRewrite)
        assertTrue(report.hardTriggers.any { it.code == "complete_reply_copy" })
    }

    @Test
    fun formatOutputRequestSkipsHardTriggers() = runBlocking {
        val previous = "夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手。"
        val report = analyzeChinese(
            previous,
            history(previous),
            userText = "请按指定格式重新输出上一轮内容。",
        )

        assertEquals("format_output", report.intent)
        assertFalse(report.shouldRewrite)
        assertEquals("accept", report.action)
    }

    @Test
    fun memoryDisabledForcesBasicDetectionWithoutEmbedding() = runBlocking {
        var calls = 0
        val embedding = RpDedupEmbeddingAvailability(
            available = false,
            unavailableReason = "memory_disabled",
            embed = { inputs ->
                calls += 1
                inputs.map { deterministicVector(it) }
            },
        )
        val previous = "他推开窗户，冷风灌进房间，桌上的纸张被吹得四处翻飞。"
        val candidate = "她走到书架旁，抽出一本旧书，翻开封面后发现里面夹着一张泛黄的照片。"
        val report = analyzeChinese(
            candidate,
            history(previous),
            settings = RpDedupSettings(enabled = true, mode = RpDedupMode.SMART),
            embedding = embedding,
        )

        assertEquals(0, calls)
        assertEquals("basic", report.mode)
        assertNull(report.semanticScore)
        assertEquals("memory_disabled", report.embeddingUnavailableReason)
        assertFalse(report.embeddingUsed)
    }

    @Test
    fun fullModeUsesEmbeddingCacheAndInvalidatesWhenModelChanges() = runBlocking {
        var calls = 0
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-a",
            modelName = "Embedding A",
            embed = { inputs ->
                calls += 1
                inputs.map { deterministicVector(it) }
            },
        )
        val previous = "他推开窗户，冷风灌进房间，桌上的纸张被吹得四处翻飞。"
        val candidate = "她走到书架旁，抽出一本旧书，翻开封面后发现里面夹着一张泛黄的照片。"
        val settings = RpDedupSettings(enabled = true, mode = RpDedupMode.FULL)
        val budget = RpDedupEmbeddingBudget(4)

        val first = analyzeChinese(candidate, history(previous), settings = settings, embedding = availability, budget = budget)
        assertEquals(1, calls)
        assertTrue(first.embeddingUsed)
        assertNotNull(first.semanticScore)

        val second = analyzeChinese(candidate, history(previous), settings = settings, embedding = availability, budget = budget)
        assertEquals("All vectors should be reused from cache", 1, calls)
        assertTrue(second.embeddingUsed)

        val otherModel = availability.copy(modelId = "embedding-b")
        val third = analyzeChinese(candidate, history(previous), settings = settings, embedding = otherModel, budget = budget)
        assertEquals("A new embedding model must not reuse the old vectors", 2, calls)
        assertTrue(third.embeddingUsed)
    }

    @Test
    fun smartModeSkipsEmbeddingForObviousPassAndObviousRepeat() = runBlocking {
        var calls = 0
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-smart",
            embed = { inputs ->
                calls += 1
                inputs.map { deterministicVector(it) }
            },
        )
        val settings = RpDedupSettings(enabled = true, mode = RpDedupMode.SMART)
        val previous = "夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手，目光越过昏暗的客厅。"
        val lowRepeat = "她在厨房里把刚洗好的青菜放进竹篮，水珠顺着叶尖滴到石板上，窗外的麻雀落在电线杆顶端，街角面包店刚亮起灯。"
        val pass = analyzeChinese(lowRepeat, history(previous), settings = settings, embedding = availability)
        assertFalse(pass.shouldRewrite)
        assertFalse(pass.embeddingUsed)
        assertEquals(0, calls)
        assertEquals("smart", pass.mode)

        val obviousRepeat = analyzeChinese(previous, history(previous), settings = settings, embedding = availability)
        assertTrue(obviousRepeat.shouldRewrite)
        assertFalse(obviousRepeat.embeddingUsed)
        assertEquals(0, calls)
    }

    @Test
    fun smartModeUsesEmbeddingOnlyForGrayZone() = runBlocking {
        var calls = 0
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-gray",
            embed = { inputs ->
                calls += 1
                inputs.map { deterministicVector(it) }
            },
        )
        val previous = "夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手，目光越过昏暗的客厅。"
        val gray = "夜色压在窗棂上，客厅里的灯光忽明忽暗。林墨站在门边，手指搭在冰冷的金属把手上，目光越过昏暗的门外。"
        val report = analyzeChinese(
            gray,
            history(previous),
            settings = RpDedupSettings(enabled = true, mode = RpDedupMode.SMART),
            embedding = availability,
        )

        assertTrue(
            "Expected gray zone, cheap=${report.cheapScore} hard=${report.hardTriggers}",
            report.cheapScore in 0.45f..0.82f && report.hardTriggers.isEmpty(),
        )
        assertEquals(1, calls)
        assertTrue(report.embeddingUsed)
        assertEquals("smart", report.mode)
    }

    @Test
    fun semanticConfirmationCanPushGrayCandidateOverThreshold() = runBlocking {
        val previous = "夜色压在窗棂上，风从走廊尽头缓缓吹来。林墨站在门边，手指扣住冰冷的金属把手，目光越过昏暗的客厅。"
        val gray = "夜色压在窗棂上，客厅里的灯光忽明忽暗。林墨站在门边，手指搭在冰冷的金属把手上，目光越过昏暗的门外。"
        val lightReport = analyzeChinese(
            gray,
            history(previous),
            settings = RpDedupSettings(enabled = true, mode = RpDedupMode.LIGHT),
            embedding = unavailableEmbedding,
        )
        assertTrue(lightReport.cheapScore in 0.45f..0.75f)

        var calls = 0
        val identicalVectorEmbedding = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-semantic",
            embed = { inputs ->
                calls += 1
                inputs.map { vector(1, 0, 0, 0) }
            },
        )
        val threshold = lightReport.cheapScore + 0.05f
        val report = analyzeChinese(
            gray,
            history(previous),
            settings = RpDedupSettings(
                enabled = true,
                mode = RpDedupMode.SMART,
                threshold = threshold,
            ),
            embedding = identicalVectorEmbedding,
        )

        assertEquals(1, calls)
        assertTrue(report.embeddingUsed)
        assertEquals(1f, report.semanticScore ?: 0f, 0.001f)
        assertTrue(report.repeatScore > lightReport.cheapScore)
        assertTrue(report.repeatScore >= threshold)
        assertTrue(report.shouldRewrite)
    }

    @Test
    fun rewritePromptContainsConcreteReasonsPreservationAndChangeRequirements() = runBlocking {
        val previous = "林墨抬头看向门口，走近两步后停顿下来，手指轻轻敲着桌沿。"
        val candidate = "苏晴抬头看向窗户，走近桌边后停顿片刻，目光落在摊开的地图上。"
        val report = analyzeChinese(candidate, history(previous))
        val prompt = engine.buildRewritePrompt(
            candidateText = candidate,
            history = history(previous),
            report = report,
            attempt = 1,
        )

        assertTrue(prompt.contains("主要问题"))
        assertTrue(prompt.contains("动作链") || prompt.contains("段落"))
        assertTrue(prompt.contains("必须保留"))
        assertTrue(prompt.contains("本次必须改变"))
        assertTrue(prompt.contains("不要只替换同义词"))
        assertTrue(prompt.contains("不要输出"))
    }

    @Test
    fun embeddingBudgetCapsCallsAcrossRewriteAttempts() = runBlocking {
        var calls = 0
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-budget",
            embed = { inputs ->
                calls += 1
                inputs.map { deterministicVector(it) }
            },
        )
        val settings = RpDedupSettings(enabled = true, mode = RpDedupMode.FULL, embeddingCallLimit = 1)
        val budget = RpDedupEmbeddingBudget(settings.embeddingCallLimit)
        val previous = "他推开窗户，冷风灌进房间，桌上的纸张被吹得四处翻飞，窗外的雨声越来越密。"
        analyzeChinese(
            "她走到书架旁，抽出一本旧书，翻开封面后发现里面夹着一张泛黄的照片，照片背面写着一行褪色的字。",
            history(previous),
            settings = settings,
            embedding = availability,
            budget = budget,
        )
        val second = analyzeChinese(
            "院子里的树叶被风吹得沙沙作响，远处传来钟声，石阶上的积水映出摇晃的灯光和模糊的人影。",
            history(previous),
            settings = settings,
            embedding = availability,
            budget = budget,
        )

        assertEquals(1, calls)
        assertFalse(second.embeddingUsed)
        assertNull(second.semanticScore)
        assertEquals("embedding_call_limit_reached", second.embeddingUnavailableReason)
        assertEquals("basic", second.mode)
    }

    @Test
    fun embeddingFailureTimeoutAndDimensionMismatchDegradeToBasic() = runBlocking {
        val previous = "他推开窗户，冷风灌进房间，桌上的纸张被吹得四处翻飞。"
        val candidate = "她走到书架旁，抽出一本旧书，翻开封面后发现里面夹着一张泛黄的照片。"
        val settings = RpDedupSettings(enabled = true, mode = RpDedupMode.FULL)

        val failing = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-fail",
            embed = { error("network failed") },
        )
        val failed = analyzeChinese(candidate, history(previous), settings = settings, embedding = failing)
        assertFalse(failed.embeddingUsed)
        assertNull(failed.semanticScore)
        assertEquals("basic", failed.mode)
        assertEquals("embedding_failed", failed.embeddingUnavailableReason)

        val timedOut = RpDedupEngine(embedTimeoutMs = 20L)
        val timingOut = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-timeout",
            embed = {
                delay(1_000L)
                emptyList()
            },
        )
        val timeout = timedOut.analyze(
            candidateText = candidate,
            history = history(previous),
            settings = settings,
            context = context(),
            embedding = timingOut,
            budget = RpDedupEmbeddingBudget(settings.embeddingCallLimit),
        )
        assertFalse(timeout.embeddingUsed)
        assertNull(timeout.semanticScore)
        assertEquals("basic", timeout.mode)
        assertEquals("embedding_timeout", timeout.embeddingUnavailableReason)

        val mismatched = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-dim",
            embed = { inputs -> inputs.mapIndexed { index, _ -> if (index == 0) vector(1, 0, 0) else vector(1, 0) } },
        )
        val mismatch = analyzeChinese(candidate, history(previous), settings = settings, embedding = mismatched)
        assertFalse(mismatch.embeddingUsed)
        assertNull(mismatch.semanticScore)
        assertEquals("basic", mismatch.mode)
        assertEquals("dimension_mismatch", mismatch.embeddingUnavailableReason)
    }

    @Test
    fun longTextEmbeddingInputHonorsCharacterLimit() = runBlocking {
        val previous = "风从山谷吹来，松林在夜色中起伏，远处的灯火沿着河岸延伸，像一条安静的线。" +
            "他沿着石阶慢慢向上，脚下的青苔被露水打湿，远处的钟声断断续续地传来。".repeat(55)
        val candidate = "雨落在屋顶上，窗内的灯光照着摊开的地图，桌角压着一枚磨损的硬币，墙上的影子轻轻晃动。" +
            "她把手中的信纸折好，放进抽屉最深处，然后听见门外传来一阵急促的脚步声。".repeat(55)
        var maxInput = 0
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-long",
            embed = { inputs ->
                maxInput = maxOf(maxInput, inputs.maxOfOrNull { it.length } ?: 0)
                inputs.map { deterministicVector(it) }
            },
        )
        val report = analyzeChinese(
            candidate,
            history(previous),
            settings = RpDedupSettings(enabled = true, mode = RpDedupMode.FULL),
            embedding = availability,
        )

        assertTrue(report.embeddingUsed)
        assertTrue("Embedding input must be capped, was $maxInput", maxInput <= RP_DEDUP_EMBEDDING_MAX_CHARS)
        assertTrue(report.embeddingInputChars <= RP_DEDUP_EMBEDDING_MAX_CHARS)
    }

    @Test
    fun metadataAndStatusBlocksDoNotEnterSemanticEmbedding() = runBlocking {
        val previous = """
            时间：午夜 23:40
            【状态】
            HP：100
            地点：旧公寓走廊
            雨声敲打着走廊的窗户，她把湿透的雨伞靠在门边，抬头看向楼梯尽头那盏忽明忽暗的灯，脚步却停在原地没有继续向前。
        """.trimIndent()
        val candidate = """
            时间：午夜 23:40
            【状态】
            HP：100
            地点：旧公寓走廊
            楼梯上的灯忽明忽暗，她握紧冰冷的扶手，慢慢向上走去，旧木台阶在脚下发出细微的吱呀声，墙上的影子也跟着轻轻摇晃。
        """.trimIndent()
        val captured = mutableListOf<String>()
        val availability = RpDedupEmbeddingAvailability(
            available = true,
            modelId = "embedding-filter",
            embed = { inputs ->
                captured += inputs
                inputs.map { deterministicVector(it) }
            },
        )
        val report = analyzeChinese(
            candidate,
            history(previous),
            settings = RpDedupSettings(enabled = true, mode = RpDedupMode.FULL),
            embedding = availability,
        )

        assertTrue(report.embeddingUsed)
        assertTrue(captured.isNotEmpty())
        assertTrue(captured.none { it.contains("HP") || it.contains("【状态】") || it.contains("时间：") })
    }

    @Test
    fun preGenerationConstraintUsesRecentPatternsWithoutScoresOrEmbedding() = runBlocking {
        val previous = "林墨抬头看向门口，走近两步后停顿下来，低声说：“等等。”他心里有些不安。"
        val constraint = engine.buildPreGenerationConstraint(listOf(previous), "继续。")

        assertNotNull(constraint)
        assertTrue(constraint!!.contains("段落结构") || constraint.contains("动作顺序"))
        assertFalse(constraint.contains("repeat_score"))
        assertFalse(constraint.contains("向量"))
        assertFalse(constraint.contains("0."))

        assertNull(engine.buildPreGenerationConstraint(listOf(previous), "请复述刚才的内容。"))
        assertNull(engine.buildPreGenerationConstraint(listOf(previous), "请仿写上一段的句式。"))
        assertNull(engine.buildPreGenerationConstraint(emptyList(), "继续。"))
    }

    @Test
    fun structuralChangeAndQualitySelectionRejectSynonymOnlyOrOffTopicRewrite() = runBlocking {
        val original = "林墨抬头看向门口，走近两步后停顿下来，手指轻轻敲着桌沿，心里有些不安。"
        val synonymOnly = "林墨抬起视线望向房门，靠近两步后停住，手指轻轻叩着桌面，内心有些忐忑。"
        assertFalse(engine.hasStructuralChange(original, synonymOnly))

        val structurallyChanged = "门边的影子动了一下，林墨没有立刻靠近，而是先退到墙后，压低呼吸观察走廊。"
        assertTrue(engine.hasStructuralChange(original, structurallyChanged))

        val offTopic = "量子计算机利用叠加态进行并行计算，能够在特定问题上显著缩短求解时间。"
        assertTrue(
            engine.candidateQuality(offTopic, original, RpDedupReport(
                mode = "basic",
                embeddingAvailable = false,
                embeddingUsed = false,
                embeddingUnavailableReason = "memory_disabled",
                cheapScore = 0.2f,
                semanticScore = null,
                repeatScore = 0.2f,
                action = "accept",
                retryCount = 0,
                historyMessageCount = 1,
            )) < 0.5f,
        )
    }

    @Test
    fun historyExtractionOnlyUsesAcceptedAssistantBody() {
        val messages = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第一轮"))),
            UIMessage(
                role = MessageRole.ASSISTANT,
                finishedAt = kotlinx.datetime.LocalDateTime(2026, 12, 18, 1, 0),
                parts = listOf(
                    UIMessagePart.Reasoning("隐藏推理"),
                    UIMessagePart.Text("第一轮已接受正文。"),
                    UIMessagePart.Notice("RP分析", "1. 字段内容"),
                    UIMessagePart.Tool(
                        toolCallId = "call-1",
                        toolName = "workspace_read",
                        input = "{\"path\":\"a.txt\"}",
                        output = listOf(UIMessagePart.Text("工具结果里的长文本不能当正文")),
                    ),
                ),
            ),
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮"))),
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(UIMessagePart.Text("正在生成的当前回复不应进入历史")),
            ),
        )
        val snapshot = extractRpDedupHistory(messages)

        assertEquals(1, snapshot.history.size)
        assertEquals("第一轮已接受正文。", snapshot.history.single().text)
        assertEquals("第二轮", snapshot.latestUserText)
        assertTrue(snapshot.history.single().branchId.isNotBlank())
    }

    @Test
    fun branchAndContentChangesProduceDifferentCacheKeysAndBranchIds() {
        val user1 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第一轮")))
        val reply1 = UIMessage(
            role = MessageRole.ASSISTANT,
            finishedAt = kotlinx.datetime.LocalDateTime(2026, 12, 18, 1, 0),
            parts = listOf(UIMessagePart.Text("回复。")),
        )
        val user2 = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮")))
        val snapshotA = extractRpDedupHistory(listOf(user1, reply1, user2))
        val editedReply = reply1.copy(parts = listOf(UIMessagePart.Text("被编辑后的回复。")))
        val snapshotB = extractRpDedupHistory(listOf(user1, editedReply, user2))

        assertFalse(snapshotA.history.single().branchId == snapshotB.history.single().branchId)
        assertFalse(snapshotA.prefixHash == snapshotB.prefixHash)

        val keyA = RpDedupVectorCache.buildKey("c", "branch-a", "m1", "model", "文本")
        val keyB = RpDedupVectorCache.buildKey("c", "branch-b", "m1", "model", "文本")
        assertNotNull(keyA)
        assertFalse(keyA == keyB)
    }

    @Test
    fun settingsNormalizeBoundsAndDefaultsRemainSafe() {
        val defaults = RpDedupSettings()
        assertFalse(defaults.enabled)
        assertEquals(RpDedupMode.SMART, defaults.mode)
        assertEquals(0.70f, defaults.threshold, 0.0001f)
        assertEquals(1, defaults.maxRetries)
        assertEquals(4, defaults.historyWindow)
        assertEquals(2, defaults.embeddingCallLimit)
        assertTrue(defaults.streamBuffering)

        val normalized = RpDedupSettings(
            threshold = Float.NaN,
            maxRetries = 9,
            historyWindow = 0,
            embeddingCallLimit = 99,
        ).normalized()
        assertEquals(0.70f, normalized.threshold, 0.0001f)
        assertEquals(2, normalized.maxRetries)
        assertEquals(1, normalized.historyWindow)
        assertEquals(4, normalized.embeddingCallLimit)
    }
}
