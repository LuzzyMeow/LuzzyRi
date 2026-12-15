package me.rerere.rikkahub.ui.components.message.streaming

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 聊天流式吐字样式预设。
 *
 * key 与 Settings.displaySetting.luminaStreamingPreset 的存储值保持一致。
 */
enum class LuminaStreamingPreset(val key: String, val durationMillis: Int) {
    SOFT("soft", 2600),
    FLOW("flow", 1800),
    VIVID("vivid", 1300);

    companion object {
        val DEFAULT = FLOW

        fun fromKey(key: String?): LuminaStreamingPreset =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * 只负责“已显示到第几个字素”的纯逻辑；不依赖 Compose，便于 JVM 单测。
 *
 * 吐字队列按字素推进，默认约 30 字/秒。积压超过最大追赶延迟（1.2 秒对应的字数）时直接跳到边界，
 * 避免长回复越落越远。同时参与动效的尾部字素数最多 240。
 */
class LuminaRevealController(
    private val charsPerSecond: Float = DEFAULT_CHARS_PER_SECOND,
    private val maxCatchUpDelaySeconds: Float = DEFAULT_MAX_CATCH_UP_DELAY_SECONDS,
    val maxAnimatedChars: Int = DEFAULT_MAX_ANIMATED_CHARS,
) {
    companion object {
        const val DEFAULT_CHARS_PER_SECOND = 30f
        const val DEFAULT_MAX_CATCH_UP_DELAY_SECONDS = 1.2f
        const val DEFAULT_MAX_ANIMATED_CHARS = 240

        fun splitGraphemes(text: String): List<String> = splitLuminaGraphemes(text)
    }

    var text: String = ""
        private set

    var revealedCount: Int = 0
        private set

    var isStreaming: Boolean = false
        private set

    private var graphemes: List<String> = emptyList()
    private var charOffsets: IntArray = intArrayOf(0)
    private var accumulator: Double = 0.0

    val totalCount: Int
        get() = graphemes.size

    val pendingCount: Int
        get() = (totalCount - revealedCount).coerceAtLeast(0)

    val isCaughtUp: Boolean
        get() = revealedCount >= totalCount

    val catchUpLimitChars: Int
        get() = maxOf(1, (charsPerSecond * maxCatchUpDelaySeconds).roundToInt())

    val animatedStartIndex: Int
        get() = maxOf(0, revealedCount - maxAnimatedChars)

    val animatedGlyphCount: Int
        get() = revealedCount - animatedStartIndex

    val revealedGraphemes: List<String>
        get() = graphemes.subList(0, revealedCount)

    val revealedText: String
        get() = text.substring(0, charOffsetAt(revealedCount))

    /** 第 [graphemeIndex] 个字素在 [text] 中的 UTF-16 字符偏移。 */
    fun charOffsetAt(graphemeIndex: Int): Int {
        val index = graphemeIndex.coerceIn(0, graphemes.size)
        return charOffsets[index]
    }

    fun reset() {
        text = ""
        graphemes = emptyList()
        charOffsets = intArrayOf(0)
        revealedCount = 0
        accumulator = 0.0
        isStreaming = false
    }

    /**
     * 同步最新文本。
     *
     * - 非流式：立刻显示全文。
     * - 流式：保留已显示的字素；文本缩短、编辑或替换时回退到公共前缀。
     */
    fun updateText(newText: String, streaming: Boolean) {
        val newGraphemes = splitLuminaGraphemes(newText)
        val commonPrefix = commonPrefixLength(graphemes, newGraphemes)
        val wasStreaming = isStreaming

        text = newText
        graphemes = newGraphemes
        val offsets = IntArray(newGraphemes.size + 1)
        var offset = 0
        newGraphemes.forEachIndexed { index, grapheme ->
            offset += grapheme.length
            offsets[index + 1] = offset
        }
        charOffsets = offsets
        isStreaming = streaming

        if (!streaming) {
            revealedCount = newGraphemes.size
            accumulator = 0.0
            return
        }

        if (revealedCount > newGraphemes.size || commonPrefix < revealedCount) {
            revealedCount = minOf(revealedCount, commonPrefix, newGraphemes.size)
        }
        if (!wasStreaming && commonPrefix == 0) {
            revealedCount = 0
            accumulator = 0.0
        }
    }

    /** 推进 [deltaSeconds] 秒的吐字；积压超过追赶上限时直接显示到边界。 */
    fun advance(deltaSeconds: Double) {
        if (!isStreaming) return
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0.0) return
        if (revealedCount >= graphemes.size) {
            accumulator = 0.0
            return
        }

        val backlog = graphemes.size - revealedCount
        if (backlog > catchUpLimitChars) {
            revealedCount = graphemes.size
            accumulator = 0.0
            return
        }

        accumulator += deltaSeconds * charsPerSecond
        val whole = kotlin.math.floor(accumulator + 1e-9).toInt()
        if (whole <= 0) return
        accumulator = (accumulator - whole).coerceAtLeast(0.0)
        revealedCount = (revealedCount + whole).coerceAtMost(graphemes.size)
        if (revealedCount >= graphemes.size) {
            accumulator = 0.0
        }
    }

    fun advance(deltaSeconds: Float) = advance(deltaSeconds.toDouble())

    private fun commonPrefixLength(a: List<String>, b: List<String>): Int {
        val limit = minOf(a.size, b.size)
        var index = 0
        while (index < limit && a[index] == b[index]) {
            index++
        }
        return index
    }
}

/**
 * 字素安全切分：Android 上优先使用 android.icu.text.BreakIterator，本地 JVM 单测回退到
 * codepoint 聚类（组合记号、肤色修饰、ZWJ 序列、国旗、键帽等不会被拆开）。
 */
fun splitLuminaGraphemes(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    if (icuBreakIteratorAvailable) {
        runCatching { return splitWithIcu(text) }
    }
    return splitWithCodepoints(text)
}

private val icuBreakIteratorAvailable: Boolean by lazy {
    runCatching {
        val iterator = android.icu.text.BreakIterator.getCharacterInstance()
        iterator.setText("a")
        iterator.next() == 1
    }.getOrDefault(false)
}

private fun splitWithIcu(text: String): List<String> {
    val iterator = android.icu.text.BreakIterator.getCharacterInstance()
    iterator.setText(text)
    val result = ArrayList<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != android.icu.text.BreakIterator.DONE) {
        result.add(text.substring(start, end))
        start = end
        end = iterator.next()
    }
    return result
}

private fun splitWithCodepoints(text: String): List<String> {
    val result = ArrayList<String>()
    var index = 0
    val length = text.length
    while (index < length) {
        val start = index
        var cp = text.codePointAt(index)
        index += Character.charCount(cp)

        // 国旗由两个区域指示符组成
        if (isRegionalIndicator(cp) && index < length) {
            val next = text.codePointAt(index)
            if (isRegionalIndicator(next)) {
                index += Character.charCount(next)
                cp = next
            }
        }

        while (index < length) {
            val next = text.codePointAt(index)
            val nextLength = Character.charCount(next)
            if (cp == '\r'.code && next == '\n'.code) {
                index += nextLength
                cp = next
                continue
            }
            if (next == ZERO_WIDTH_JOINER) {
                index += nextLength
                if (index < length) {
                    val joined = text.codePointAt(index)
                    index += Character.charCount(joined)
                    cp = joined
                    continue
                }
                break
            }
            if (isGraphemeExtend(next)) {
                index += nextLength
                cp = next
                continue
            }
            break
        }
        result.add(text.substring(start, index))
    }
    return result
}

private const val ZERO_WIDTH_JOINER = 0x200D

private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

private fun isGraphemeExtend(cp: Int): Boolean {
    if (cp == 0xFE0E || cp == 0xFE0F) return true
    if (cp in 0xE0100..0xE01EF) return true
    if (cp in 0x1F3FB..0x1F3FF) return true
    if (cp in 0xE0020..0xE007F) return true
    if (cp == 0x20E3) return true
    return when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt() -> true
        else -> false
    }
}

/**
 * 流式文字“流光吐字”渲染。
 *
 * - 非流式：直接渲染全文，不创建无限动画、不绘渐变/光晕。
 * - 流式：按字素以约 30 字/秒推进，尾部最多 240 字带流动渐变，下面叠一层 blur(4.dp)、
 *   alpha≈0.35 的同色光晕；最新吐出的字素段做 180ms 的 alpha/blur/translationY 入场。
 */
@Composable
fun LuminaStreamingText(
    text: String,
    streaming: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    preset: LuminaStreamingPreset = LuminaStreamingPreset.FLOW,
) {
    if (!streaming) {
        Text(
            text = text,
            modifier = modifier,
            style = style,
        )
        return
    }
    LuminaStreamingContent(
        text = text,
        modifier = modifier,
        style = style,
        preset = preset,
    )
}

@Composable
private fun LuminaStreamingContent(
    text: String,
    modifier: Modifier,
    style: TextStyle,
    preset: LuminaStreamingPreset,
) {
    val controller = remember { LuminaRevealController() }
    val latestText by rememberUpdatedState(text)

    var displayedText by remember { mutableStateOf("") }
    var revealedCount by remember { mutableIntStateOf(0) }
    var freshStartGlyph by remember { mutableIntStateOf(0) }
    var freshEndGlyph by remember { mutableIntStateOf(0) }
    var freshRevision by remember { mutableIntStateOf(0) }
    var containerWidthPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        var lastFrameNanos = withFrameNanos { it }
        while (true) {
            val frameNanos = withFrameNanos { it }
            val deltaSeconds = ((frameNanos - lastFrameNanos) / 1_000_000_000.0)
                .coerceIn(0.0, 0.25)
            lastFrameNanos = frameNanos

            controller.updateText(latestText, streaming = true)
            controller.advance(deltaSeconds)
            val current = controller.revealedCount
            if (current != revealedCount) {
                if (current > revealedCount) {
                    val animatedStart = maxOf(0, current - controller.maxAnimatedChars)
                    val freshStart = maxOf(animatedStart, revealedCount)
                    if (freshStart < current) {
                        freshStartGlyph = freshStart
                        freshEndGlyph = current
                        freshRevision++
                    }
                } else {
                    freshStartGlyph = current
                    freshEndGlyph = current
                }
                revealedCount = current
                displayedText = controller.revealedText
            }
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "lumina_flow")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = preset.durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "lumina_phase",
    )

    val brushColors = luminaBrushColors(preset)
    val spanPx = maxOf(containerWidthPx.toFloat(), 1f) * 1.6f
    val startX = -spanPx + phase * spanPx * 2f
    val brush = Brush.linearGradient(
        colors = brushColors,
        start = Offset(startX, 0f),
        end = Offset(startX + spanPx, 0f),
    )

    val visibleText = displayedText
    val tailStartGlyph = maxOf(0, revealedCount - controller.maxAnimatedChars)
    val tailStartChar = controller.charOffsetAt(tailStartGlyph).coerceIn(0, visibleText.length)
    val freshStartClamped = freshStartGlyph.coerceIn(tailStartGlyph, revealedCount)
    val freshEndClamped = freshEndGlyph.coerceIn(freshStartClamped, revealedCount)
    val freshStartChar = controller.charOffsetAt(freshStartClamped).coerceIn(0, visibleText.length)
    val freshEndChar = controller.charOffsetAt(freshEndClamped).coerceIn(freshStartChar, visibleText.length)
    val hasFresh = freshEndChar > freshStartChar

    val entrance = remember { Animatable(1f) }
    LaunchedEffect(freshRevision) {
        if (freshEndChar > freshStartChar) {
            entrance.snapTo(0f)
            entrance.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        }
    }
    val entranceProgress = entrance.value
    val showFreshOverlay = hasFresh && entranceProgress < 1f

    val baseText = buildAnnotatedString {
        append(visibleText)
        if (tailStartChar < visibleText.length) {
            addStyle(SpanStyle(brush = brush), tailStartChar, visibleText.length)
        }
        if (showFreshOverlay) {
            addStyle(SpanStyle(brush = null, alpha = 0f), freshStartChar, freshEndChar)
        }
    }

    val glowText = buildAnnotatedString {
        append(visibleText)
        if (tailStartChar < visibleText.length) {
            addStyle(SpanStyle(brush = brush), tailStartChar, visibleText.length)
        }
    }

    val overlayText = buildAnnotatedString {
        append(visibleText)
        if (freshStartChar > 0) {
            addStyle(SpanStyle(brush = null, alpha = 0f), 0, freshStartChar)
        }
        if (freshEndChar < visibleText.length) {
            addStyle(SpanStyle(brush = null, alpha = 0f), freshEndChar, visibleText.length)
        }
        addStyle(SpanStyle(brush = brush), freshStartChar, freshEndChar)
    }

    Box(modifier = modifier.onSizeChanged { containerWidthPx = it.width }) {
        // 光晕拖尾：带 blur(4.dp)、alpha≈0.35 的同渐变副本，画在文字下层
        Text(
            text = glowText,
            style = style.copy(color = Color.Transparent),
            modifier = Modifier
                .blur(radius = 4.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                .graphicsLayer { alpha = 0.35f },
        )
        Text(
            text = baseText,
            style = style,
        )
        if (showFreshOverlay) {
            Text(
                text = overlayText,
                style = style,
                modifier = Modifier
                    .graphicsLayer {
                        alpha = entranceProgress
                        translationY = (1f - entranceProgress) * 6.dp.toPx()
                    }
                    .blur(
                        radius = 6.dp * (1f - entranceProgress),
                        edgeTreatment = BlurredEdgeTreatment.Unbounded,
                    ),
            )
        }
    }
}

@Composable
private fun luminaBrushColors(preset: LuminaStreamingPreset): List<Color> {
    val scheme = MaterialTheme.colorScheme
    return when (preset) {
        LuminaStreamingPreset.SOFT -> listOf(
            scheme.primary.copy(alpha = 0.55f),
            scheme.primary,
            scheme.secondary.copy(alpha = 0.55f),
            scheme.primary.copy(alpha = 0.55f),
        )
        LuminaStreamingPreset.FLOW -> listOf(
            scheme.primary,
            scheme.tertiary,
            scheme.secondary,
            scheme.primary,
        )
        LuminaStreamingPreset.VIVID -> listOf(
            Color(0xFFFF5F6D),
            Color(0xFFFFC371),
            Color(0xFF47E6B1),
            Color(0xFF4CC9F0),
            Color(0xFF9D7CFF),
            Color(0xFFFF5F6D),
        )
    }
}
