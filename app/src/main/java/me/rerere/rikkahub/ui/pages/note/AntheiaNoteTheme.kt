package me.rerere.rikkahub.ui.pages.note

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/**
 * Antheia-MD 的正文与界面令牌（取自 antheia-theme 的 LIGHT / DARK 调色板）。
 * 笔记页的阅读排版、表格、代码块、引用/提示块和列表统一引用这一套语义色，
 * 保证亮暗切换时只改颜色和必要布局，不改变排版度量。
 */
internal data class AntheiaNoteColors(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val border: Color,
    val borderStrong: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val heading: Color,
    val accent: Color,
    val accentMuted: Color,
    val selection: Color,
    val quoteText: Color,
    val quoteBar: Color,
    val codeBg: Color,
    val codeFg: Color,
    val codeBorder: Color,
    val inlineCodeBg: Color,
    val inlineCodeFg: Color,
    val link: Color,
    val hr: Color,
    val tableBorder: Color,
    val tableHeaderBg: Color,
    val tableLine: Color,
    val taskDone: Color,
    val mathFg: Color,
    val highlight: Color,
    val marker: Color,
    val danger: Color,
    val warning: Color,
    val success: Color,
    val info: Color,
    val calloutNoteBg: Color,
    val calloutNoteBar: Color,
    val calloutNoteFg: Color,
    val calloutTipBg: Color,
    val calloutTipBar: Color,
    val calloutTipFg: Color,
    val calloutImportantBg: Color,
    val calloutImportantBar: Color,
    val calloutImportantFg: Color,
    val calloutWarningBg: Color,
    val calloutWarningBar: Color,
    val calloutWarningFg: Color,
    val calloutCautionBg: Color,
    val calloutCautionBar: Color,
    val calloutCautionFg: Color,
    val syntaxKeyword: Color,
    val syntaxString: Color,
    val syntaxNumber: Color,
    val syntaxComment: Color,
    val syntaxFunction: Color,
    val syntaxOperator: Color,
    val syntaxPunctuation: Color,
    val syntaxType: Color,
    val syntaxAttribute: Color,
)

private val AntheiaLightColors = AntheiaNoteColors(
    bg = Color(0xFFFCFCFA),
    surface = Color(0xFFF5F5F2),
    surfaceAlt = Color(0xFFF0F0EC),
    border = Color(0xFFE2E2DD),
    borderStrong = Color(0xFFCFCFC8),
    text = Color(0xFF2A2C30),
    textMuted = Color(0xFF63676E),
    textFaint = Color(0xFF696F78),
    heading = Color(0xFF14161A),
    accent = Color(0xFF1F2226),
    accentMuted = Color(0xFF5C5C61),
    selection = Color(0x1F1F2226),
    quoteText = Color(0xFF5C6169),
    quoteBar = Color(0xFFC4C8CF),
    codeBg = Color(0xFFF4F4F0),
    codeFg = Color(0xFF33363B),
    codeBorder = Color(0xFFE4E4DF),
    inlineCodeBg = Color(0xFFEEEEEA),
    inlineCodeFg = Color(0xFFA03C22),
    link = Color(0xFF1F2226),
    hr = Color(0xFFDEDED8),
    tableBorder = Color(0xFFDDDDD6),
    tableHeaderBg = Color(0xFFF3F3EF),
    tableLine = Color(0x122A2C30),
    taskDone = Color(0xFF3D8B40),
    mathFg = Color(0xFF1F2933),
    highlight = Color(0xFFFFF3A3),
    marker = Color(0xFFA9AEB6),
    danger = Color(0xFFCC0014),
    warning = Color(0xFFAD4500),
    success = Color(0xFF186329),
    info = Color(0xFF0062C6),
    calloutNoteBg = Color(0xFFE4EEF6),
    calloutNoteBar = Color(0xFF0A6DD4),
    calloutNoteFg = Color(0xFF0A5FB8),
    calloutTipBg = Color(0xFFE6EFE6),
    calloutTipBar = Color(0xFF1E7A36),
    calloutTipFg = Color(0xFF186329),
    calloutImportantBg = Color(0xFFEFE9F0),
    calloutImportantBar = Color(0xFF7D3C98),
    calloutImportantFg = Color(0xFF7D3C98),
    calloutWarningBg = Color(0xFFF5EAE1),
    calloutWarningBar = Color(0xFFB84A00),
    calloutWarningFg = Color(0xFFA03F00),
    calloutCautionBg = Color(0xFFF7E6E4),
    calloutCautionBar = Color(0xFFC81E1E),
    calloutCautionFg = Color(0xFFC81E1E),
    syntaxKeyword = Color(0xFFA03E9A),
    syntaxString = Color(0xFF2E7D32),
    syntaxNumber = Color(0xFFB45309),
    syntaxComment = Color(0xFF848A93),
    syntaxFunction = Color(0xFF1B6FA8),
    syntaxOperator = Color(0xFF63676E),
    syntaxPunctuation = Color(0xFF6B7078),
    syntaxType = Color(0xFF8A6D1F),
    syntaxAttribute = Color(0xFF6B4FBF),
)

private val AntheiaDarkColors = AntheiaNoteColors(
    bg = Color(0xFF1C1C1E),
    surface = Color(0xFF232326),
    surfaceAlt = Color(0xFF2C2C2E),
    border = Color(0xFF38383A),
    borderStrong = Color(0xFF48484A),
    text = Color(0xFFE8E8EA),
    textMuted = Color(0xFFABABB0),
    textFaint = Color(0xFF8C8C91),
    heading = Color(0xFFF2F2F4),
    accent = Color(0xFFE8E8EA),
    accentMuted = Color(0xFFABABB0),
    selection = Color(0x40E8E8EA),
    quoteText = Color(0xFFABABB0),
    quoteBar = Color(0xFF5C5C61),
    codeBg = Color(0xFF262629),
    codeFg = Color(0xFFD8D8DC),
    codeBorder = Color(0xFF3A3A3C),
    inlineCodeBg = Color(0xFF2C2C2E),
    inlineCodeFg = Color(0xFFE8B86D),
    link = Color(0xFFF2F2F4),
    hr = Color(0xFF3A3A3C),
    tableBorder = Color(0xFF3A3A3C),
    tableHeaderBg = Color(0xFF2C2C2E),
    tableLine = Color(0x17E8E8EA),
    taskDone = Color(0xFF32D74B),
    mathFg = Color(0xFFD8D8DC),
    highlight = Color(0xFF6B5B1E),
    marker = Color(0xFF77777C),
    danger = Color(0xFFFF6961),
    warning = Color(0xFFFF9F0A),
    success = Color(0xFF32D74B),
    info = Color(0xFF409CFF),
    calloutNoteBg = Color(0xFF1A2634),
    calloutNoteBar = Color(0xFF0A84FF),
    calloutNoteFg = Color(0xFF79B8FF),
    calloutTipBg = Color(0xFF1E2E24),
    calloutTipBar = Color(0xFF30D158),
    calloutTipFg = Color(0xFF30D158),
    calloutImportantBg = Color(0xFF2C2233),
    calloutImportantBar = Color(0xFFBF5AF2),
    calloutImportantFg = Color(0xFFCB7DF5),
    calloutWarningBg = Color(0xFF33291C),
    calloutWarningBar = Color(0xFFFF9F0A),
    calloutWarningFg = Color(0xFFFF9F0A),
    calloutCautionBg = Color(0xFF332021),
    calloutCautionBar = Color(0xFFFF453A),
    calloutCautionFg = Color(0xFFFF453A),
    syntaxKeyword = Color(0xFFFC5FA3),
    syntaxString = Color(0xFF9FD88A),
    syntaxNumber = Color(0xFFE5A86C),
    syntaxComment = Color(0xFF8C8C91),
    syntaxFunction = Color(0xFF7FC8F8),
    syntaxOperator = Color(0xFFABABB0),
    syntaxPunctuation = Color(0xFF8C8C91),
    syntaxType = Color(0xFFE5C07B),
    syntaxAttribute = Color(0xFFC0A5E8),
)

@Composable
internal fun rememberAntheiaNoteColors(): AntheiaNoteColors {
    val dark = LocalDarkMode.current || MaterialTheme.colorScheme.background.luminance() < 0.35f
    return remember(dark) { if (dark) AntheiaDarkColors else AntheiaLightColors }
}

/** Antheia-MD 样式表的排版度量；亮暗主题保持一致。 */
internal object AntheiaNoteMetrics {
    val spaceXs = 4.dp
    val spaceSm = 8.dp
    val spaceMd = 14.dp
    val spaceLg = 22.dp
    val spaceXl = 36.dp

    val radiusControl = 5.dp
    val radiusMenu = 7.dp
    val radiusDialog = 10.dp
    val radiusCode = 6.dp
    val radiusInline = 4.dp

    val bodySize = 16.sp
    val bodyLineHeight = 24.sp
    val paragraphGap = 14.dp
    val contentMaxWidth = 736.dp
    val codeSize = 13.6.sp
    val codeLineHeight = 20.sp
    val tableSize = 14.sp
    val tableLineHeight = 21.sp
    val headingScale = floatArrayOf(2.0f, 1.5f, 1.25f, 1.0f, 0.875f, 0.85f)

    fun headingSize(level: Int): Float = when (level.coerceIn(1, 6)) {
        1 -> 32f
        2 -> 24f
        3 -> 20f
        4 -> 16f
        5 -> 14f
        else -> 13.6f
    }
}
