package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.localmodels.LocalModelKind
import me.rerere.rikkahub.data.localmodels.LocalModelSource
import me.rerere.rikkahub.data.localmodels.RemoteModelDetail
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「发现」页构造的远端条目类型必须跟随目录里同一仓库的声明。
 *
 * 回归背景：原实现一律按 [LocalModelKind.CHAT] 构造，而目录命中要求 repository + fileName + sha256
 * 三者全等；于是用户下载 `Qwen/Qwen3-Embedding-0.6B-GGUF` 的其它量化版本时，条目被标成聊天模型，
 * 「设为记忆向量模型」入口就不出现。
 */
class ModelHubRemoteKindTest {

    private fun detail(
        id: String,
        tags: List<String> = emptyList(),
        source: LocalModelSource = LocalModelSource.HF_MIRROR,
    ) = RemoteModelDetail(
        id = id,
        author = id.substringBefore('/'),
        name = id.substringAfter('/', id),
        description = "",
        tags = tags,
        license = "apache-2.0",
        downloads = 0,
        likes = 0,
        createdAt = null,
        lastModified = null,
        ggufFiles = emptyList(),
        revision = null,
        source = source,
    )

    @Test
    fun `embedding repository is inferred as embedding`() {
        // 目录里声明为嵌入模型的仓库，任意量化版本都应按仓库判定。
        assertEquals(
            LocalModelKind.EMBEDDING,
            inferRemoteKind(detail("Qwen/Qwen3-Embedding-0.6B-GGUF")),
        )
    }

    @Test
    fun `chat repository is inferred as chat`() {
        assertEquals(
            LocalModelKind.CHAT,
            inferRemoteKind(detail("unsloth/Qwen3.5-0.8B-GGUF")),
        )
    }

    @Test
    fun `repository missing from catalog falls back to chat`() {
        // 发现页下载的绝大多数是聊天模型；未知仓库不该被当成嵌入模型而隐藏聊天入口。
        assertEquals(
            LocalModelKind.CHAT,
            inferRemoteKind(detail("someone/unknown-gguf")),
        )
    }

    @Test
    fun `kind inference ignores the source`() {
        // HF 两个主机是同一仓库，类型不应随搜索源变化。
        assertEquals(
            LocalModelKind.EMBEDDING,
            inferRemoteKind(detail("Qwen/Qwen3-Embedding-0.6B-GGUF", source = LocalModelSource.HUGGINGFACE)),
        )
    }
}
