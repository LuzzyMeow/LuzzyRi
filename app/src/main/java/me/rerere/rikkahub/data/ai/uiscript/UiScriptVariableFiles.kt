package me.rerere.rikkahub.data.ai.uiscript

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.model.UiScript
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val variableFileJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** 解析会话变量文件；损坏时返回 null，调用方应保留内存中的现有变量而不是清空。 */
internal fun readUiScriptVariables(file: File): Map<String, String>? {
    if (!file.isFile) return emptyMap()
    return runCatching {
        val element = variableFileJson.parseToJsonElement(file.readText()) as? JsonObject
            ?: return@runCatching null
        element.entries.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.let { key to it.content }
        }.toMap()
    }.getOrNull()
}

/**
 * 会话文件中的值优先，只有缺失的键才用脚本默认值补。
 *
 * 这个顺序不能反过来：否则升级脚本后所有已存在变量都会被默认值覆盖。
 */
internal fun mergeUiScriptVariables(
    persisted: Map<String, String>,
    scripts: List<UiScript>,
): LinkedHashMap<String, String> {
    val merged = LinkedHashMap<String, String>(persisted)
    for (script in scripts) {
        for ((key, value) in script.defaultVariables) {
            merged.putIfAbsent(key, value)
        }
    }
    return merged
}

internal fun atomicWriteUiScriptVariables(file: File, content: String) {
    file.parentFile?.mkdirs()
    val temp = File(file.parentFile, "${file.name}.tmp")
    temp.writeText(content)
    val moved = runCatching {
        Files.move(
            temp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }.isSuccess
    if (!moved) {
        file.writeText(content)
        temp.delete()
    }
}
