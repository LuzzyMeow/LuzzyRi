package me.rerere.rikkahub.utils

import android.content.Context
import android.net.Uri
import android.util.Log
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Modality
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.files.FileUtils
import me.rerere.rikkahub.ui.context.Navigator
import kotlin.uuid.Uuid

private const val TAG = "ChatUtil"

fun navigateToChatPage(
    navigator: Navigator,
    chatId: Uuid = Uuid.random(),
    initText: String? = null,
    initFiles: List<Uri> = emptyList(),
    initFileNames: List<String> = emptyList(),
    initFileMimes: List<String> = emptyList(),
    nodeId: Uuid? = null,
    acceptsExternalShares: Boolean = false,
) {
    Log.i(TAG, "navigateToChatPage: navigate to $chatId")
    navigator.clearAndNavigate(
        Screen.Chat(
            id = chatId.toString(),
            text = initText,
            files = initFiles.map { it.toString() },
            fileNames = initFileNames,
            fileMimes = initFileMimes,
            nodeId = nodeId?.toString(),
            acceptsExternalShares = acceptsExternalShares,
        )
    )
}

fun Context.copyMessageToClipboard(message: UIMessage) {
    this.writeClipboardText(message.toText())
}

internal fun chatAttachmentPart(
    url: String,
    fileName: String,
    mimeType: String,
    nativeImage: Boolean = true,
    nativeAudio: Boolean = true,
    nativeVideo: Boolean = true,
): UIMessagePart {
    val displayName = fileName.ifBlank { "file" }
    val resolvedMime = FileUtils.resolveUploadMimeType(displayName, mimeType)
    return when {
        resolvedMime.startsWith("image/") && nativeImage -> UIMessagePart.Image(url)
        resolvedMime.startsWith("video/") && nativeVideo -> UIMessagePart.Video(url)
        resolvedMime.startsWith("audio/") && nativeAudio -> UIMessagePart.Audio(url)
        else -> UIMessagePart.Document(
            url = url,
            fileName = displayName,
            mime = resolvedMime,
        )
    }
}

/**
 * 所有文件类型都进入附件系统：能解析的交给 DocumentAttachmentReader 抽取文本，
 * 不能解析的作为 Document 保留，模型按需通过 `/upload` 工作区工具读取。
 */
fun isAllowedFileType(fileName: String, mime: String): Boolean {
    return true
}

fun supportsNativeAudioInput(inputModalities: List<Modality>?): Boolean =
    inputModalities?.contains(Modality.AUDIO) == true

fun supportsNativeVideoInput(model: Model?, isGoogleProtocol: Boolean): Boolean =
    model != null && isGoogleProtocol
