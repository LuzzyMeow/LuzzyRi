package me.rerere.rikkahub.data.ai.dedup

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.formatRpDedupNotice
import me.rerere.rikkahub.data.ai.appendAssistantDraft
import me.rerere.rikkahub.data.ai.applyRpRequestPrompt
import me.rerere.rikkahub.data.ai.replaceNewTextParts
import me.rerere.rikkahub.data.ai.rpDedupAcceptanceAction
import me.rerere.rikkahub.data.ai.updateRpDedupNotice
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.RP_DEDUP_TITLE
import me.rerere.rikkahub.data.model.RpMemorySettings
import me.rerere.rikkahub.data.model.rpDedupNoticeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val ACCEPTED_AT = kotlinx.datetime.LocalDateTime(2026, 12, 18, 1, 0)

private fun UIMessage.accepted(): UIMessage = copy(finishedAt = ACCEPTED_AT)

class RpDedupIntegrationTest {
    @Test
    fun embeddingResolutionFollowsLatestRpMemorySettings() {
        val embeddingModel = Model(
            modelId = "embed-1",
            displayName = "Test Embedding",
            type = ModelType.EMBEDDING,
        )
        val provider = ProviderSetting.OpenAI(models = listOf(embeddingModel))
        val enabledSettings = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = embeddingModel.id),
        )
        val resolved = resolveRpDedupEmbedding(enabledSettings)
        assertTrue(resolved.available)
        assertEquals(embeddingModel.id.toString(), resolved.modelId)
        assertEquals("Test Embedding", resolved.modelName)
        assertNotNull(resolved.model)
        assertNotNull(resolved.providerSetting)

        val memoryOff = resolveRpDedupEmbedding(
            enabledSettings.copy(rpMemory = enabledSettings.rpMemory.copy(enabled = false)),
        )
        assertFalse(memoryOff.available)
        assertEquals("memory_disabled", memoryOff.unavailableReason)

        val noModel = resolveRpDedupEmbedding(
            enabledSettings.copy(rpMemory = enabledSettings.rpMemory.copy(embeddingModelId = null)),
        )
        // 未显式选择时只读回退到首个可用嵌入模型，不改写记忆设置。
        assertTrue(noModel.available)
        assertTrue(noModel.autoSelected)
        assertEquals(embeddingModel.id.toString(), noModel.modelId)
        assertEquals("Test Embedding", noModel.modelName)

        val noAvailableModel = resolveRpDedupEmbedding(
            enabledSettings.copy(
                providers = emptyList(),
                rpMemory = enabledSettings.rpMemory.copy(embeddingModelId = null),
            ),
        )
        assertFalse(noAvailableModel.available)
        assertEquals("no_embedding_model", noAvailableModel.unavailableReason)

        val chatModel = Model(modelId = "chat", type = ModelType.CHAT)
        val wrongType = resolveRpDedupEmbedding(
            enabledSettings.copy(
                providers = listOf(ProviderSetting.OpenAI(models = listOf(chatModel))),
                rpMemory = enabledSettings.rpMemory.copy(embeddingModelId = chatModel.id),
            ),
        )
        assertFalse(wrongType.available)
        assertEquals("model_not_embedding", wrongType.unavailableReason)

        val missingModel = resolveRpDedupEmbedding(
            enabledSettings.copy(
                providers = emptyList(),
            ),
        )
        assertFalse(missingModel.available)
        assertEquals("embedding_model_missing", missingModel.unavailableReason)
    }

    @Test
    fun dedupConstraintIsAppendedToCurrentRequestTailSoSystemPrefixStaysStable() {
        val system = UIMessage.system("角色设定")
        val earlier = UIMessage.user("第一轮")
        val user = UIMessage.user("继续")
        val messages = listOf(system, earlier, user)
        val first = applyRpRequestPrompt(
            messages = messages,
            rpEnhancementPrompt = "最终回复阶段",
            rpAnalysisPhase = false,
            extraUserPrompt = "本轮不要重复上一轮动作链",
        )
        val second = applyRpRequestPrompt(
            messages = messages,
            rpEnhancementPrompt = "最终回复阶段",
            rpAnalysisPhase = false,
            extraUserPrompt = "本轮请换一个动作切入点",
        )

        val firstSystem = first.first { it.role == MessageRole.SYSTEM }
            .parts.filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
        val secondSystem = second.first { it.role == MessageRole.SYSTEM }.toText()
        assertEquals(firstSystem, secondSystem)
        assertTrue(firstSystem.contains("角色设定"))
        assertTrue(firstSystem.contains("最终回复阶段"))
        assertFalse(firstSystem.contains("本轮不要重复上一轮动作链"))

        assertEquals(earlier.toText(), first[1].toText())
        assertTrue(first.last().toText().endsWith("本轮不要重复上一轮动作链"))
        assertTrue(second.last().toText().endsWith("本轮请换一个动作切入点"))
        assertFalse(second.last().toText().contains("本轮不要重复上一轮动作链"))

        // 约束只作用于当前请求，不写回消息历史
        assertEquals("角色设定", system.parts.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals("继续", user.parts.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test
    fun replaceNewTextPartsKeepsPriorStepsAndNonTextOutputs() {
        val previous = UIMessagePart.Notice("RP分析", "1. 字段")
        val reasoning = UIMessagePart.Reasoning("思考")
        val image = UIMessagePart.Image("file:///image.png")
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                previous,
                UIMessagePart.Text("旧步骤正文"),
                reasoning,
                UIMessagePart.Text("初稿一"),
                image,
                UIMessagePart.Text("初稿二"),
            ),
        )
        val replaced = replaceNewTextParts(message, newPartsFrom = 3, replacement = "重写后的正文")

        assertEquals(listOf(previous, UIMessagePart.Text("旧步骤正文"), reasoning), replaced.parts.take(3))
        assertEquals(UIMessagePart.Text("重写后的正文"), replaced.parts[3])
        assertEquals(image, replaced.parts[4])
        assertEquals(5, replaced.parts.size)
    }

    @Test
    fun candidateBranchHashStaysStableWhenAcceptedReplyBecomesHistory() {
        val user = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第一轮")))
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("第一轮回复正文。")),
        ).accepted()
        val beforeReply = extractRpDedupHistory(listOf(user))
        val candidateBranchId = candidateRpDedupBranchHash(beforeReply.prefixHash, reply)

        val nextTurn = extractRpDedupHistory(
            listOf(
                user,
                reply,
                UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮"))),
            ),
        )
        assertEquals(1, nextTurn.history.size)
        assertEquals(candidateBranchId, nextTurn.history.single().branchId)

        val edited = extractRpDedupHistory(
            listOf(
                user,
                reply.copy(parts = listOf(UIMessagePart.Text("编辑后的回复正文。"))),
                UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮"))),
            ),
        )
        assertFalse(candidateBranchId == edited.history.single().branchId)
    }

    @Test
    fun debugJsonContainsRequiredFieldsButNoReplyTextPreview() {
        val report = RpDedupReport(
            mode = "basic",
            embeddingAvailable = false,
            embeddingUsed = false,
            embeddingUnavailableReason = "memory_disabled",
            cheapScore = 0.71f,
            semanticScore = null,
            repeatScore = 0.71f,
            action = "accept",
            retryCount = 0,
            historyMessageCount = 2,
            hardTriggers = listOf(RpDedupHardTrigger("long_fragment_copy", "秘密剧情片段")),
            localParagraph = RpDedupParagraphScore(0, "秘密段落预览", 0.8f, 0),
        )
        val json = report.toJson().toString()
        for (field in listOf(
            "mode",
            "embedding_available",
            "embedding_used",
            "embedding_unavailable_reason",
            "cheap_score",
            "semantic_score",
            "repeat_score",
            "action",
            "retry_count",
            "history_message_count",
        )) {
            assertTrue("Missing $field in $json", json.contains("\"$field\""))
        }
        assertTrue(json.contains("\"semantic_score\":null"))
        assertFalse(json.contains("秘密"))
    }

    @Test
    fun dedupNoticeUpdatesInPlaceWithoutChangingBranchFingerprint() {
        val user = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第一轮")))
        val baseReply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Notice("RP分析", "1. 字段内容"),
                UIMessagePart.Text("第一轮回复正文。"),
            ),
        ).accepted()
        val pendingReply = baseReply.copy(
            parts = listOf(
                UIMessagePart.Notice("RP分析", "1. 字段内容"),
                UIMessagePart.Notice(RP_DEDUP_TITLE, "正在生成并检查与近期回复的重复…"),
                UIMessagePart.Text("第一轮回复正文。"),
            ),
        )
        val updated = updateRpDedupNotice(
            finished = pendingReply,
            newPartsFrom = 3,
            noticeText = "结果：通过",
        )

        assertEquals(1, updated.parts.count { it is UIMessagePart.Notice && it.title == RP_DEDUP_TITLE })
        assertEquals(
            "结果：通过",
            updated.parts.filterIsInstance<UIMessagePart.Notice>()
                .single { it.title == RP_DEDUP_TITLE }
                .text,
        )

        val beforeReply = extractRpDedupHistory(listOf(user))
        val hashWithoutNotice = candidateRpDedupBranchHash(beforeReply.prefixHash, baseReply)
        val hashWithNotice = candidateRpDedupBranchHash(beforeReply.prefixHash, updated)
        assertEquals(hashWithoutNotice, hashWithNotice)

        val nextTurn = extractRpDedupHistory(
            listOf(
                user,
                updated,
                UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮"))),
            ),
        )
        assertEquals(1, nextTurn.history.size)
        assertEquals(hashWithNotice, nextTurn.history.single().branchId)
        assertEquals("第一轮回复正文。", nextTurn.history.single().text)
    }

    @Test
    fun unfinishedAssistantDraftIsExcludedFromHistory() {
        val user = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第一轮")))
        val failedDraft = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("生成失败留下的半截草稿")),
        )
        val finished = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("已接受的正文")),
        ).accepted()
        val nextUser = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("第二轮")))

        val snapshot = extractRpDedupHistory(listOf(user, failedDraft, finished, nextUser))

        assertEquals(1, snapshot.history.size)
        assertEquals("已接受的正文", snapshot.history.single().text)
    }

    @Test
    fun dedupNoticeSummaryReportsScoresAndNeverLeaksReplyText() {
        val initial = RpDedupReport(
            mode = "smart",
            embeddingAvailable = true,
            embeddingUsed = true,
            embeddingUnavailableReason = null,
            cheapScore = 0.61f,
            semanticScore = 0.82f,
            repeatScore = 0.84f,
            action = "rewrite",
            retryCount = 0,
            historyMessageCount = 4,
            hardTriggers = listOf(RpDedupHardTrigger("action_chain_repeat", "秘密正文片段")),
            embeddingCallsUsed = 1,
        )
        val final = initial.copy(
            repeatScore = 0.32f,
            action = "accept",
            retryCount = 1,
        )
        val text = formatRpDedupNotice(
            initial = initial,
            final = final,
            rewritten = true,
            threshold = 0.70f,
        )

        assertTrue(text.contains("结果：已重写（1 次）"))
        assertTrue(text.contains("重复度：0.84 → 0.32（阈值 0.70）"))
        assertTrue(text.contains("模式：智能"))
        assertTrue(text.contains("向量：已调用（1 次）"))
        assertTrue(text.contains("历史：4 条已接受回复"))
        assertTrue(text.contains("触发：动作链重复"))
        assertFalse(text.contains("秘密"))
    }

    @Test
    fun dedupNoticeKeepsInitialTriggersAndEmbeddingCallsAfterRewrite() {
        val initial = RpDedupReport(
            mode = "smart",
            embeddingAvailable = true,
            embeddingUsed = true,
            embeddingUnavailableReason = null,
            cheapScore = 0.61f,
            semanticScore = 0.82f,
            repeatScore = 0.84f,
            action = "rewrite",
            retryCount = 0,
            historyMessageCount = 4,
            hardTriggers = listOf(RpDedupHardTrigger("consecutive_sentence_copy", "重复句")),
            embeddingCallsUsed = 1,
        )
        val final = initial.copy(
            mode = "smart",
            embeddingUsed = false,
            semanticScore = null,
            repeatScore = 0.30f,
            action = "accept",
            retryCount = 1,
            hardTriggers = emptyList(),
            embeddingCallsUsed = 1,
        )

        val text = formatRpDedupNotice(
            initial = initial,
            final = final,
            rewritten = true,
            threshold = 0.70f,
        )

        assertTrue(text.contains("触发：连续句复制"))
        assertTrue(text.contains("向量：已调用（1 次）"))
    }

    @Test
    fun appendAssistantDraftDoesNotAttachToPreviousHistoryReply() {
        val oldAssistant = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("上一轮旧回复")),
        )
        val analysis = UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Text("1. RP分析字段")),
            isSynthetic = true,
        )
        val base = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("本轮输入"))),
            oldAssistant,
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("继续"))),
            analysis,
        )

        val withDraft = base.appendAssistantDraft("本轮初稿")
        assertEquals(base.size + 1, withDraft.size)
        assertEquals("上一轮旧回复", (oldAssistant.parts.single() as UIMessagePart.Text).text)
        val draft = withDraft.last()
        assertEquals(MessageRole.ASSISTANT, draft.role)
        assertTrue(draft.isSynthetic)
        assertEquals("本轮初稿", (draft.parts.single() as UIMessagePart.Text).text)

        val continued = base.dropLast(1).appendAssistantDraft("本轮初稿")
        assertEquals(base.size, continued.size)
        val lastAssistant = continued.last()
        assertEquals(MessageRole.ASSISTANT, lastAssistant.role)
        assertEquals("本轮初稿", (lastAssistant.parts.last() as UIMessagePart.Text).text)
    }

    @Test
    fun dedupFailureNoticeDoesNotExposeRawExceptionText() {
        val report = RpDedupReport(
            mode = "basic",
            embeddingAvailable = false,
            embeddingUsed = false,
            embeddingUnavailableReason = "memory_disabled",
            cheapScore = 0.8f,
            semanticScore = null,
            repeatScore = 0.8f,
            action = "fallback_accept",
            retryCount = 1,
            historyMessageCount = 2,
            failureStage = "rewrite",
            failureReason = "java.net.SocketTimeoutException: secret-host",
        )
        val text = formatRpDedupNotice(
            initial = report.copy(action = "rewrite", failureReason = null),
            final = report,
            rewritten = false,
            threshold = 0.70f,
        )
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("SocketTimeoutException"))
        assertTrue(text.contains("降级："))
    }

    @Test
    fun dedupNoticeSummaryShowsOnlyResultLine() {
        assertEquals("通过", rpDedupNoticeSummary("结果：通过\n重复度：0.20（阈值 0.70）"))
        assertEquals("已重写（1 次）", rpDedupNoticeSummary("结果：已重写（1 次）\n触发：连续句复制"))
        assertEquals(
            "正在生成并检查与近期回复的重复…",
            rpDedupNoticeSummary("正在生成并检查与近期回复的重复…"),
        )
    }

    @Test
    fun dedupNoticeExplainsFallbackAndEmbeddingUnavailable() {
        val report = RpDedupReport(
            mode = "basic",
            embeddingAvailable = false,
            embeddingUsed = false,
            embeddingUnavailableReason = "memory_disabled",
            cheapScore = 0.80f,
            semanticScore = null,
            repeatScore = 0.80f,
            action = "fallback_accept",
            retryCount = 1,
            historyMessageCount = 2,
            failureStage = "rewrite",
            failureReason = "quality_gate",
        )
        val text = formatRpDedupNotice(
            initial = report.copy(action = "rewrite", failureStage = null, failureReason = null),
            final = report,
            rewritten = false,
            threshold = 0.70f,
        )

        assertTrue(text.contains("结果：降级放行"))
        assertTrue(text.contains("模式：基础（仅文本特征）"))
        assertTrue(text.contains("向量：未调用（RP 记忆未启用）"))
        assertTrue(text.contains("降级：重写稿质量未达标（rewrite/quality_gate）"))
    }

    @Test
    fun fallbackReportIsNotRewrittenIntoPlainAcceptInNotice() {
        val fallback = RpDedupReport(
            mode = "basic",
            embeddingAvailable = false,
            embeddingUsed = false,
            embeddingUnavailableReason = "memory_disabled",
            cheapScore = 0.2f,
            semanticScore = null,
            repeatScore = 0.2f,
            action = "fallback_accept",
            retryCount = 0,
            historyMessageCount = 2,
            failureStage = "detection",
            failureReason = "exception",
        )
        val finalReport = fallback.copy(action = rpDedupAcceptanceAction(fallback))
        val text = formatRpDedupNotice(
            initial = fallback,
            final = finalReport,
            rewritten = false,
            threshold = 0.70f,
        )

        assertEquals("fallback_accept", finalReport.action)
        assertTrue(text.contains("结果：降级放行"))
        assertTrue(text.contains("降级："))
        assertTrue(text.contains("detection/exception"))
    }
}
