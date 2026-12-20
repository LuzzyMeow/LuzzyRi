package me.rerere.rikkahub.data.subagents

import me.rerere.ai.core.Tool

/**
 * 保存当前会话为模型组装好的工具，供派遣出的子代理按需继承。
 *
 * 子代理不能直接拿到 `spawn_agent`、`ask_user` 等主会话控制工具；
 * 协作类工具由 ProviderSubAgentExecutor 按 runId 重新构造，确保 sender/owner 不错位。
 */
class SubAgentToolRegistry {
    private val entries = object : LinkedHashMap<String, List<Tool>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Tool>>?): Boolean =
            size > MAX_CONVERSATIONS
    }

    @Synchronized
    fun register(conversationId: String, tools: List<Tool>) {
        if (conversationId.isBlank()) return
        entries[conversationId] = tools.filter(::isInheritableBySubAgent)
    }

    @Synchronized
    fun get(conversationId: String): List<Tool> = entries[conversationId].orEmpty()

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private companion object {
        const val MAX_CONVERSATIONS = 64
    }
}

private val SUB_AGENT_CONTROL_OR_UI_TOOLS = setOf(
    "spawn_agent",
    "list_agents",
    "wait_agent",
    "send_message",
    "interrupt_agent",
    "read_messages",
    "task_create",
    "task_list",
    "task_get",
    "task_update",
    "task_delete",
    "ask_user",
    "phone_use",
    "ui_script_management",
    "assistant_management",
    "preset_tool_management",
    "show_image",
    "present_file",
    "draw_image_show",
)

internal fun isInheritableBySubAgent(tool: Tool): Boolean =
    tool.name !in SUB_AGENT_CONTROL_OR_UI_TOOLS && !tool.name.startsWith("team_")
