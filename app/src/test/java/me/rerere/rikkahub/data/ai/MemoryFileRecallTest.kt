package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.cosineSimilarity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class MemoryFileRecallTest {
    private val file = MemoryFile(
        path = "/topics/food.md",
        content = """
            ---
            title: 饮食
            description: 用户常提的吃食
            ---
            - [stated] 喜欢乌龙茶
        """.trimIndent(),
        updatedAt = 0,
    )

    @Test
    fun exposesFileResultsToTheRecallNode() {
        val part = MemoryFileRecallTrace(
            query = "今晚喝什么",
            modelId = "model-1",
            modelName = "向量模型",
            candidateCount = 3,
            recalls = listOf(MemoryFileRecall(file, 0.83f)),
        ).toUiToolPart()

        assertTrue(part.metadata.toString().contains("ui_only"))
        val input = Json.parseToJsonElement(part.input).jsonObject
        assertEquals("files", input["mode"]?.jsonPrimitive?.content)
        val output = Json.parseToJsonElement(
            (part.output.single() as me.rerere.ai.ui.UIMessagePart.Text).text
        ).jsonObject
        val first = output["results"]!!.jsonArray.single().jsonObject
        assertEquals("/topics/food.md", first["path"]?.jsonPrimitive?.content)
        assertEquals("饮食", first["title"]?.jsonPrimitive?.content)
        assertEquals("- 喜欢乌龙茶", first["summary"]?.jsonPrimitive?.content)
    }

    @Test
    fun productionRecallThresholdMatchesTheMemoryPolicy() {
        assertEquals(0.6f, MEMORY_FILE_RECALL_MIN_SIMILARITY)
    }

    @Test
    fun ranksFileRecallsBySimilarityAndDropsWeakMatches() {
        val other = file.copy(path = "/topics/drink.md")
        val ranked = rankMemoryFileRecalls(
            candidates = listOf(
                MemoryFileRecall(file, 0.62f),
                MemoryFileRecall(other, 0.91f),
                MemoryFileRecall(file.copy(path = "/topics/none.md"), 0.59f),
            ),
            limit = 5,
            minSimilarity = 0.6f,
        )

        assertEquals(listOf("/topics/drink.md", "/topics/food.md"), ranked.map { it.file.path })
    }

    @Test
    fun cosineSimilarityHandlesIdenticalOrthogonalAndMismatchedVectors() {
        val vector = floatArrayOf(0.6f, 0.8f)
        assertEquals(1f, cosineSimilarity(vector, vector), 1e-6f)
        assertEquals(0f, cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-6f)
        assertEquals(-1f, cosineSimilarity(floatArrayOf(1f), floatArrayOf(1f, 0f)), 1e-6f)
        assertEquals(-1f, cosineSimilarity(FloatArray(0), FloatArray(0)), 1e-6f)
    }

    @Test
    fun topKSimilaritiesSortByScoreAndKeepTiesStable() {
        fun unit(cosine: Float) = floatArrayOf(cosine, sqrt(1f - cosine * cosine))
        val files = listOf(
            file,
            file.copy(path = "/topics/drink.md"),
            file.copy(path = "/topics/place.md"),
            file.copy(path = "/topics/person.md"),
            file.copy(path = "/topics/work.md"),
            file.copy(path = "/topics/other.md"),
        )
        val scored = scoreMemoryFiles(
            queryVector = floatArrayOf(1f, 0f),
            files = files,
            fileVectors = listOf(
                unit(0.2f),
                unit(0.9f),
                unit(0.5f),
                unit(0.5f),
                unit(0.7f),
                unit(1f),
            ),
        )

        val ranked = rankMemoryFileSimilarities(scored, limit = 5)

        assertEquals(5, ranked.size)
        assertEquals("/topics/other.md", ranked.first().file.path)
        assertEquals(0.9f, ranked[1].score, 1e-5f)
        assertEquals(0.7f, ranked[2].score, 1e-5f)
        assertEquals(0.5f, ranked[3].score, 1e-5f)
        assertEquals(0.5f, ranked[4].score, 1e-5f)
        // 得分相同的两条按路径排序，结果稳定
        assertEquals("/topics/person.md", ranked[3].file.path)
        assertEquals("/topics/place.md", ranked[4].file.path)
        assertTrue(rankMemoryFileSimilarities(scored, limit = 0).isEmpty())
    }

    @Test
    fun recallTestSnippetCollapsesWhitespaceAndTruncates() {
        assertEquals("- 喜欢乌龙茶", memoryRecallTestSnippet(file))
        val long = file.copy(content = "---\ntitle: t\n---\n" + "word ".repeat(60))
        val snippet = memoryRecallTestSnippet(long, limit = 20)
        assertTrue(snippet.length <= 21)
        assertTrue(snippet.endsWith("…"))
        assertEquals("word word word word", memoryRecallTestSnippet(file.copy(content = "---\ntitle: t\n---\nword\n\n  word\nword\nword"), limit = 20))
    }

    @Test
    fun embeddingTextKeepsTitleSummaryAndBody() {
        val text = memoryFileEmbeddingText(file)
        assertTrue(text.contains("饮食"))
        assertTrue(text.contains("用户常提的吃食"))
        assertTrue(text.contains("喜欢乌龙茶"))
    }
}
