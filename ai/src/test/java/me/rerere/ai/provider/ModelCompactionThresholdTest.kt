package me.rerere.ai.provider

import me.rerere.ai.util.json
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelCompactionThresholdTest {
    @Test
    fun `model compaction threshold round trips and old models default to global`() {
        val model = Model(modelId = "test-model", compactionThresholdTokens = 272_000)
        val encoded = json.encodeToString(Model.serializer(), model)
        val decoded = json.decodeFromString(Model.serializer(), encoded)
        assertEquals(272_000, decoded.compactionThresholdTokens)

        val oldModel = json.decodeFromString(Model.serializer(), "{\"modelId\":\"old-model\"}")
        assertEquals(null, oldModel.compactionThresholdTokens)
    }
}
