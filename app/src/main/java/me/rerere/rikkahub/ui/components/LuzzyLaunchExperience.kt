package me.rerere.rikkahub.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import me.rerere.rikkahub.R

private const val INTRO_DURATION_MS = 1_650
private const val REVEAL_DURATION_MS = 420

/**
 * 单帧允许计入动画时钟的最大帧间隔（32ms，约 2 帧 @60Hz）。
 *
 * 冷启动时主线程会被同步初始化阻塞数秒（实测约 3 秒，logcat 里是
 * `Choreographer: Skipped 34 frames!` 与 `HWUI: Davey! duration=2975ms`）。
 * 这段时间内没有任何帧，阻塞解除后的**第一帧**帧间隔就接近 3000ms。
 * 若按真实帧间隔推进动画时钟，1.65 秒的开屏动画会在这**一帧内**从 0 直接跳到 1，
 * 用户只会看到静止的底板（图标/标题/光晕的 alpha 全部还是 0），动画等于没播。
 * 因此把每帧增量钳制到正常帧间隔量级，让动画在任何阻塞下都至少完整播放
 * 与 [INTRO_DURATION_MS] / [REVEAL_DURATION_MS] 对应的**有效帧时间**。
 */
private const val MAX_FRAME_STEP_NANOS = 32_000_000L

private object LuzzyLaunchProcessState {
    var startedInProcess: Boolean = false
}

private val introEasing = CubicBezierEasing(0.22f, 0f, 0f, 1f)
private val revealEasing = CubicBezierEasing(0.3f, 0f, 0f, 1f)

/**
 * 用「钳制后的帧间隔」推进进度，替代 `Animatable.animateTo`。
 *
 * `animateTo` 按帧时钟的真实时间推进：主线程阻塞 3 秒后，它看到的第一帧 elapsed
 * 已超过整个动画时长，于是把进度直接推到终点，动画一帧都没画出来。
 * 这里自己累加 [withFrameNanos] 的帧间隔，并把单帧增量钳制到
 * [MAX_FRAME_STEP_NANOS]，保证动画至少播放完整时长。
 *
 * 第一帧只记录时间戳不累加，因此进度停留在 0 一帧，保留「首帧不是完整 logo」的语义。
 */
private suspend fun driveProgress(
    durationMs: Int,
    easing: Easing,
    onProgress: (Float) -> Unit,
) {
    val totalNanos = durationMs * 1_000_000L
    var elapsed = 0L
    var last = 0L
    onProgress(easing.transform(0f))
    while (elapsed < totalNanos) {
        val now = withFrameNanos { it }
        if (last != 0L) {
            val delta = now - last
            // 启动阻塞/掉帧时单帧可能跨越数百毫秒甚至数秒；
            // 只按正常帧间隔计入动画时钟，保证动画至少播放完整时长。
            elapsed += delta.coerceAtMost(MAX_FRAME_STEP_NANOS)
        }
        last = now
        onProgress(easing.transform((elapsed.toFloat() / totalNanos).coerceIn(0f, 1f)))
    }
}

@Composable
fun LuzzyLaunchExperience(
    enabled: Boolean = true,
    restoredActivity: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }

    // 同一进程内旋转/重建走内容直入。进程死亡后恢复的最近任务没有品牌层兜底时，
    // 完整聊天路由（WebView/播放器等）会在首帧组合期间阻塞主线程，只剩系统启动窗空白。
    val processContinuation = restoredActivity && LuzzyLaunchProcessState.startedInProcess
    val restoredProcessFirstFrame = restoredActivity && !processContinuation
    var introFinished by remember { mutableStateOf(processContinuation || restoredProcessFirstFrame) }
    var contentVisible by remember { mutableStateOf(processContinuation) }
    var overlayVisible by remember { mutableStateOf(!processContinuation) }
    var introProgress by remember { mutableFloatStateOf(if (introFinished) 1f else 0f) }
    var revealProgress by remember { mutableFloatStateOf(0f) }

    // 用 Unit 作 key：进度是每帧变化的状态，若拿它当 key 会每帧重启协程。
    LaunchedEffect(Unit) {
        LuzzyLaunchProcessState.startedInProcess = true
        if (!introFinished) {
            // 品牌场景本身是首个轻量帧；它先画出低透明度品牌图标，再开始完整动画。
            driveProgress(
                durationMs = INTRO_DURATION_MS,
                easing = LinearEasing,
            ) { value -> introProgress = value }
            introFinished = true
        } else if (restoredProcessFirstFrame) {
            // 等轻量品牌帧真正绘制后再组合完整路由，避免重路由组合阻塞站在空白启动窗上。
            withFrameNanos { }
            withFrameNanos { }
        }
        contentVisible = true
    }

    LaunchedEffect(contentVisible, overlayVisible) {
        if (contentVisible && overlayVisible) {
            withFrameNanos { }
            delay(60)
            // 退场同样抗阻塞：首页首帧慢时，420ms 的扩散不能在瞬间完成。
            driveProgress(
                durationMs = REVEAL_DURATION_MS,
                easing = revealEasing,
            ) { value -> revealProgress = value }
            overlayVisible = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (contentVisible) {
            content()
        }

        if (overlayVisible) {
            LuzzyLaunchScene(
                introProgress = introProgress,
                revealProgress = revealProgress,
            )
        }
    }
}

@Composable
private fun LuzzyLaunchScene(
    introProgress: Float,
    revealProgress: Float,
) {
    val colorScheme = MaterialTheme.colorScheme
    // 主线程可能在首帧前被数据库初始化阻塞。保留低透明度的品牌图标，
    // 避免阻塞解除后的第一帧显示空白底色，再由动画推进到完整图标。
    val arrival = 0.14f + 0.86f * phase(introProgress, start = 0f, end = 0.2f)
    val titleReveal = phase(introProgress, start = 0.24f, end = 0.52f)
    val accentReveal = phase(introProgress, start = 0.18f, end = 0.56f)
    val finalFade = 1f - phase(revealProgress, start = 0f, end = 0.82f)
    // 起始帧（introProgress = 0）保持低透明度图标和无标题状态，既能让阻塞后的首帧有品牌
    // 反馈，也不会变成一张静止的完整 logo 画面。
    val imageScale = (0.86f + 0.14f * arrival) * (1f + 0.025f * revealProgress)
    val cardShape = RoundedCornerShape(36)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .background(colorScheme.background),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val focus = Offset(size.width * 0.5f, size.height * 0.43f)
            val primaryGlowRadius = size.minDimension * 0.76f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colorScheme.primary.copy(alpha = 0.105f * accentReveal),
                        colorScheme.primary.copy(alpha = 0.025f * accentReveal),
                        Color.Transparent,
                    ),
                    center = focus,
                    radius = primaryGlowRadius,
                ),
                radius = primaryGlowRadius,
                center = focus,
            )

            val warmGlowCenter = Offset(size.width * 0.74f, size.height * 0.6f)
            val warmGlowRadius = size.minDimension * 0.62f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colorScheme.secondary.copy(alpha = 0.055f * accentReveal),
                        Color.Transparent,
                    ),
                    center = warmGlowCenter,
                    radius = warmGlowRadius,
                ),
                radius = warmGlowRadius,
                center = warmGlowCenter,
            )

            val reveal = phase(revealProgress, start = 0f, end = 1f)
            if (reveal > 0f) {
                val revealCenter = Offset(
                    x = size.width * 0.5f,
                    y = size.height * 0.5f - size.minDimension * 0.075f,
                )
                val farthestCorner = hypot(
                    max(revealCenter.x, size.width - revealCenter.x),
                    max(revealCenter.y, size.height - revealCenter.y),
                )
                val revealRadius = farthestCorner * 1.05f * reveal
                val feather = 22.dp.toPx()

                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.92f to Color.Transparent,
                            0.975f to colorScheme.primary.copy(alpha = 0.11f * (1f - reveal)),
                            1f to Color.Transparent,
                        ),
                        center = revealCenter,
                        radius = revealRadius + feather,
                    ),
                    radius = revealRadius + feather,
                    center = revealCenter,
                )
                drawCircle(
                    color = Color.Transparent,
                    radius = revealRadius,
                    center = revealCenter,
                    blendMode = BlendMode.Clear,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-14).dp)
                .graphicsLayer { alpha = finalFade },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier.size(202.dp),
                contentAlignment = Alignment.Center,
            ) {
                LaunchHalo(
                    introProgress = introProgress,
                    revealProgress = revealProgress,
                )

                Image(
                    painter = painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .offset(y = 5.dp * (1f - arrival))
                        .graphicsLayer {
                            alpha = arrival
                            scaleX = imageScale
                            scaleY = imageScale
                        }
                        .size(128.dp)
                        .shadow(
                            elevation = 10.dp,
                            shape = cardShape,
                            ambientColor = colorScheme.primary.copy(alpha = 0.2f),
                            spotColor = colorScheme.secondary.copy(alpha = 0.14f),
                        )
                        .clip(cardShape)
                        .background(colorScheme.surfaceContainerLow, cardShape)
                        .border(1.dp, colorScheme.outline.copy(alpha = 0.18f), cardShape),
                )
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = "LuzzyRi",
                color = colorScheme.onBackground,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (1.1f - 0.55f * titleReveal).sp,
                modifier = Modifier
                    .offset(y = 9.dp * (1f - titleReveal))
                    .graphicsLayer { alpha = titleReveal },
            )
        }
    }
}

@Composable
private fun LaunchHalo(
    introProgress: Float,
    revealProgress: Float,
) {
    val colorScheme = MaterialTheme.colorScheme
    val fadeIn = phase(introProgress, start = 0.06f, end = 0.3f)
    val arcProgress = phase(introProgress, start = 0.08f, end = 0.44f)
    val exitFade = 1f - phase(revealProgress, start = 0f, end = 0.7f)

    Canvas(Modifier.fillMaxSize()) {
        val center = this.center
        val haloRadius = size.minDimension * 0.47f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    colorScheme.primary.copy(alpha = 0.095f * fadeIn),
                    colorScheme.tertiary.copy(alpha = 0.025f * fadeIn),
                    Color.Transparent,
                ),
                center = center,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = center,
        )

        val arcRadius = size.minDimension * 0.445f
        val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
        val arcTopLeft = Offset(center.x - arcRadius, center.y - arcRadius)
        val arcStart = 208f
        val arcSweep = 100f * arcProgress
        val arcAlpha = fadeIn * exitFade
        drawArc(
            color = colorScheme.tertiary.copy(alpha = 0.5f * arcAlpha),
            startAngle = 29f, sweepAngle = 63f * arcProgress, useCenter = false,
            topLeft = arcTopLeft, size = arcSize,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
        )
        val arcBrush = Brush.sweepGradient(
            colors = listOf(
                colorScheme.primary.copy(alpha = 0f),
                colorScheme.primary.copy(alpha = 0.7f),
                colorScheme.tertiary.copy(alpha = 0.5f),
                colorScheme.secondary.copy(alpha = 0f),
            ),
            center = center,
        )

        drawArc(
            brush = arcBrush,
            startAngle = arcStart,
            sweepAngle = arcSweep,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            alpha = arcAlpha,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
        )

        if (arcSweep > 1f) {
            val headAngle = Math.toRadians((arcStart + arcSweep).toDouble())
            val headCenter = Offset(
                x = center.x + cos(headAngle).toFloat() * arcRadius,
                y = center.y + sin(headAngle).toFloat() * arcRadius,
            )
            drawCircle(
                color = colorScheme.tertiary.copy(alpha = 0.84f * arcAlpha),
                radius = 2.dp.toPx(),
                center = headCenter,
            )
        }
    }
}

private fun phase(
    progress: Float,
    start: Float,
    end: Float,
): Float = introEasing.transform(
    ((progress - start) / (end - start)).coerceIn(0f, 1f),
)
