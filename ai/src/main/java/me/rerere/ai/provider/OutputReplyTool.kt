package me.rerere.ai.provider

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool

/**
 * RP-Hub 的 Gemini 抗截断输出协议：模型通过唯一函数工具提交最终正文。
 * 文案与参数结构与 RP-Hub 保持一致。
 */
object OutputReplyTool {
    const val NAME = "output_reply"
    const val INSTRUCTION = "需通过 `$NAME` 工具提交回复，不要用普通正文代替工具调用。"
    val REMINDER = "(${INSTRUCTION.removeSuffix("。")})"

    const val DESCRIPTION =
        "将本次回复交给聊天界面显示。遵守现有输出规则，正文及需要附带的面板、图片标记、变量更新块等全部放入 content，不在普通消息中重复输出。检索工具返回结果后，只传新增回复内容。"

    val tool: Tool = Tool(
        name = NAME,
        description = DESCRIPTION,
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putJsonObject("content") {
                        put("type", "string")
                        put("description", "本次回复的原文，保留原有格式；作为 JSON 字符串正确转义。")
                    }
                },
                required = listOf("content"),
                additionalProperties = false,
            )
        },
        execute = { emptyList() },
    )
}
