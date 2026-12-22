package me.rerere.rikkahub.utils

import java.util.concurrent.atomic.AtomicReference

/**
 * 聊天历史加载/投影的轻量计时事件。
 *
 * 事件只携带计数与耗时等数值字段，不记录消息正文、文件内容或用户标识。
 */
data class HistoryPerfEvent(
    val name: String,
    val durationNanos: Long,
    val fields: Map<String, Long> = emptyMap(),
)

fun interface HistoryPerfSink {
    fun record(event: HistoryPerfEvent)
}

/**
 * 可注入的计时收集器。默认不安装 sink，此时所有计时点只是少量空判断；
 * 调试或测试可安装自定义 sink 收集分段耗时。
 */
object HistoryPerfTrace {
    private val sink = AtomicReference<HistoryPerfSink?>(null)

    val isEnabled: Boolean
        get() = sink.get() != null

    fun setSink(newSink: HistoryPerfSink?) {
        sink.set(newSink)
    }

    fun clearSink() {
        sink.set(null)
    }

    fun record(name: String, durationNanos: Long, fields: Map<String, Long> = emptyMap()) {
        sink.get()?.record(HistoryPerfEvent(name, durationNanos, fields))
    }

    @PublishedApi
    internal fun sinkOrNull(): HistoryPerfSink? = sink.get()
}

/**
 * 仅在安装了 sink 时计时；未启用时只做一次 volatile 读取，不分配事件或字段 Map。
 * inline 后可以在 suspend 块内使用，异常或取消时仍会记录已经消耗的时间。
 */
inline fun <T> timedHistoryPerf(
    name: String,
    fields: () -> Map<String, Long> = { emptyMap() },
    block: () -> T,
): T {
    val sink = HistoryPerfTrace.sinkOrNull()
    if (sink == null) return block()
    val started = System.nanoTime()
    try {
        return block()
    } finally {
        sink.record(HistoryPerfEvent(name, System.nanoTime() - started, fields()))
    }
}
