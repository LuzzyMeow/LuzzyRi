package me.rerere.rikkahub.data.ai

import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.RpMemoryMode
import me.rerere.rikkahub.data.model.RpMemoryRecallTrace
import me.rerere.rikkahub.data.model.RpMemorySettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecallLoggingTest {
    private val assistant = Assistant(
        name = "RP role",
        memoryMode = AssistantMemoryMode.RP,
    )
    private val settings = Settings(
        rpMemory = RpMemorySettings(enabled = true, mode = RpMemoryMode.ENHANCED),
    )

    @Test
    fun `successful memory recall is written to logs without exposing the query`() {
        Logging.clear()
        logMemoryRecall(
            assistant = assistant,
            settings = settings,
            latestUserText = "SECRET QUERY SHOULD NOT BE LOGGED",
            memoryEntries = emptyList(),
            memoryFiles = emptyList(),
            rpTrace = RpMemoryRecallTrace(
                query = "SECRET QUERY SHOULD NOT BE LOGGED",
                modelId = "embedding-model",
                modelName = "Embedding Model",
                candidateCount = 7,
                recalls = emptyList(),
                durationMs = 42,
            ),
            fileTrace = null,
            durationMs = 50,
        )

        val log = Logging.getTextLogs().single { it.tag == "MemoryRecall" }
        assertTrue(log.message.contains("模式=RP"))
        assertTrue(log.message.contains("状态=成功（0 命中）"))
        assertTrue(log.message.contains("候选=7"))
        assertTrue(log.message.contains("命中=0"))
        assertTrue(log.message.contains("模型=Embedding Model"))
        assertTrue(log.message.contains("耗时=42ms"))
        assertFalse(log.message.contains("SECRET QUERY"))
    }

    @Test
    fun `failed memory recall is still written to logs`() {
        Logging.clear()
        logMemoryRecall(
            assistant = assistant,
            settings = settings,
            latestUserText = "hello",
            memoryEntries = emptyList(),
            memoryFiles = emptyList(),
            rpTrace = RpMemoryRecallTrace(
                query = "hello",
                modelId = "embedding-model",
                modelName = "Embedding Model",
                candidateCount = 3,
                recalls = emptyList(),
                error = "embedding endpoint failed: SECRET QUERY SHOULD NOT BE LOGGED",
                durationMs = 18,
            ),
            fileTrace = null,
            durationMs = 25,
        )

        val log = Logging.getTextLogs().single { it.tag == "MemoryRecall" }
        assertTrue(log.message.contains("状态=失败"))
        assertTrue(log.message.contains("错误=召回失败"))
        assertFalse(log.message.contains("embedding endpoint failed"))
        assertFalse(log.message.contains("SECRET QUERY"))
    }
}
