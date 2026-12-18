package me.rerere.rikkahub.data.ai.transformers

import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.io.File

object DocumentAsPromptTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (messages.none { message -> message.parts.any { it is UIMessagePart.Document } }) {
            return messages
        }
        val job = currentCoroutineContext()[Job]
        val checkActive: () -> Unit = { job?.ensureActive() }
        return withContext(Dispatchers.IO) {
            transformDocumentMessages(
                messages = messages,
                checkActive = checkActive,
                resolveFile = { document ->
                    runCatching { document.url.toUri().toFile() }.getOrNull()
                },
            )
        }
    }

    /**
     * 把请求副本中的 [UIMessagePart.Document] 原位替换成有界文本说明。
     *
     * 不再把它们整包 `readText()`，也不把原始 Document part 留在发给供应商的消息里：
     * - ZIP/TAR/GZIP 只解析元信息、条目和少量文本预览，绝不整包解压；
     * - 未知二进制只给出元信息和路径，由工作区工具按需读取；
     * - 同一条消息内保持原有顺序，重复构建得到相同文本（利于前缀缓存）。
     */
    internal fun transformDocumentMessages(
        messages: List<UIMessage>,
        resolveFile: (UIMessagePart.Document) -> File?,
        checkActive: () -> Unit = {},
        maxTotalChars: Int = MAX_TOTAL_DOCUMENT_PROMPT_CHARS,
    ): List<UIMessage> {
        var remainingChars = maxTotalChars.coerceAtLeast(0)
        val seenDocuments = mutableSetOf<String>()
        return messages.map { message ->
            if (message.parts.none { it is UIMessagePart.Document }) return@map message
            message.copy(
                parts = buildList {
                    message.parts.forEach { part ->
                        if (part !is UIMessagePart.Document) {
                            add(part)
                            return@forEach
                        }
                        checkActive()
                        val file = resolveFile(part)
                        val documentKey = file?.let { runCatching { it.canonicalPath }.getOrNull() }
                            ?: part.url
                        if (!seenDocuments.add(documentKey)) {
                            val marker = "[Duplicate attachment omitted: ${escapeAttribute(part.fileName)}]"
                            remainingChars = (remainingChars - marker.length).coerceAtLeast(0)
                            add(UIMessagePart.Text(marker))
                            return@forEach
                        }
                        val workspacePath = file?.let { resolveWorkspacePath(it) }
                        val perFileBudget = minOf(MAX_DOCUMENT_PROMPT_CHARS, remainingChars)
                        val content = if (file == null) {
                            AttachmentPromptContent(
                                text = "[ERROR, invalid file uri: ${escapeAttribute(part.fileName)}]",
                                truncated = true,
                            )
                        } else {
                            DocumentAttachmentReader.read(
                                file = file,
                                fileName = part.fileName,
                                mime = part.mime,
                                workspacePath = workspacePath,
                                maxChars = perFileBudget,
                                checkActive = checkActive,
                            )
                        }
                        remainingChars = (remainingChars - content.text.length).coerceAtLeast(0)
                        add(
                            UIMessagePart.Text(
                                buildUploadFilePrompt(
                                    fileName = part.fileName,
                                    workspacePath = workspacePath,
                                    content = content,
                                )
                            )
                        )
                    }
                },
            )
        }
    }

    // 上传文件保存在 filesDir/upload 下, 该目录通过 proot 挂载到 workspace 的 /upload
    // 返回文件在 workspace 内的绝对路径, 便于 AI 用 workspace 工具直接读取原始文件
    private fun resolveWorkspacePath(file: File): String? {
        if (file.parentFile?.name != "upload") return null
        return "/upload/${file.name}"
    }

    private fun escapeAttribute(value: String): String =
        value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
