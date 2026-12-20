package me.rerere.rikkahub.ui.components.richtext

import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.JavascriptInterface
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.rerere.ui.toast.ToastType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.View
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.utils.escapeHtml
import me.rerere.rikkahub.utils.exportImage
import me.rerere.rikkahub.utils.toCssHex
import me.rerere.ui.webview.WEB_VIEW_ASSET_URL
import me.rerere.ui.webview.WEB_VIEW_BASE_URL
import me.rerere.ui.webview.WebView
import me.rerere.ui.webview.WebViewContentCache
import me.rerere.ui.webview.rememberWebViewState

@Composable
fun Mermaid(
    code: String,
    modifier: Modifier = Modifier,
    height: Dp = 200.dp,
    fitToWidth: Boolean = false,
    adaptiveHeight: Boolean = false,
    colorScheme: androidx.compose.material3.ColorScheme = MaterialTheme.colorScheme,
) {
    val darkMode = LocalDarkMode.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val toaster = LocalToaster.current
    val navController = LocalNavController.current
    var reportedHeightPx by remember(code, fitToWidth) { mutableStateOf<Float?>(null) }
    var expanded by remember(code) { mutableStateOf(false) }

    val jsInterface = remember {
        MermaidInterface(
            onExportImage = { base64Image ->
                runCatching {
                    activity?.let {
                        try {
                            val imageBytes = Base64.decode(base64Image, Base64.DEFAULT)
                            val bitmap =
                                BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                            context.exportImage(
                                it,
                                bitmap,
                                "mermaid_${System.currentTimeMillis()}.png"
                            )
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    toaster.show(
                        context.getString(R.string.mermaid_export_success),
                        type = ToastType.Success
                    )
                }.onFailure {
                    it.printStackTrace()
                    toaster.show(
                        context.getString(R.string.mermaid_export_failed),
                        type = ToastType.Error
                    )
                }
            },
            onHeight = { measured ->
                reportedHeightPx = measured.takeIf { it.isFinite() && it > 0f }
            },
        )
    }

    val html = remember(code, colorScheme, darkMode, fitToWidth, adaptiveHeight) {
        buildMermaidHtml(
            code = code,
            colorScheme = colorScheme,
            fitToWidth = fitToWidth,
            fitToHeight = adaptiveHeight,
        )
    }

    val webViewState = rememberWebViewState(
        data = html,
        baseUrl = WEB_VIEW_BASE_URL,
        mimeType = "text/html",
        encoding = "UTF-8",
        interfaces = mapOf(
            "AndroidInterface" to jsInterface
        ),
        settings = {
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    )

    // WebView CSS 像素与 Compose dp 同为密度无关像素；不能再除以屏幕 density。
    val measuredHeight = reportedHeightPx?.dp
    val exceedsCollapsed = adaptiveHeight && measuredHeight != null && measuredHeight > height + 4.dp
    val renderedHeight = when {
        !adaptiveHeight -> height
        measuredHeight == null -> height
        exceedsCollapsed && !expanded -> height
        else -> measuredHeight.coerceAtLeast(80.dp)
    }
    Column(
        modifier = modifier
    ) {
        WebView(
            state = webViewState,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .height(renderedHeight),
        )

        if (exceedsCollapsed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        stringResource(
                            if (expanded) R.string.mermaid_collapse else R.string.mermaid_expand
                        )
                    )
                }
            }
        }

        if (activity != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        val contentId = WebViewContentCache.store(context.cacheDir, html)
                        navController.navigate(Screen.WebView(contentId = contentId))
                    },
                ) {
                    Icon(
                        HugeIcons.View,
                        contentDescription = "Preview"
                    )
                }
                IconButton(
                    onClick = {
                        webViewState.webView?.evaluateJavascript(
                            "exportSvgToPng();",
                            null
                        )
                    },
                ) {
                    Icon(
                        HugeIcons.Download01,
                        contentDescription = stringResource(R.string.mermaid_export)
                    )
                }
            }
        }
    }
}

private class MermaidInterface(
    private val onExportImage: (String) -> Unit,
    private val onHeight: (Float) -> Unit,
) {
    @JavascriptInterface
    fun exportImage(base64Image: String) {
        onExportImage(base64Image)
    }

    @JavascriptInterface
    fun reportHeight(height: Double) {
        onHeight(height.toFloat())
    }
}

private fun buildMermaidHtml(
    code: String,
    colorScheme: ColorScheme,
    fitToWidth: Boolean,
    fitToHeight: Boolean,
): String {
    val primaryColor = colorScheme.primaryContainer.toCssHex()
    val secondaryColor = colorScheme.secondaryContainer.toCssHex()
    val tertiaryColor = colorScheme.tertiaryContainer.toCssHex()
    val background = colorScheme.background.toCssHex()
    val surface = colorScheme.surface.toCssHex()
    val onPrimary = colorScheme.onPrimaryContainer.toCssHex()
    val onSecondary = colorScheme.onSecondaryContainer.toCssHex()
    val onTertiary = colorScheme.onTertiaryContainer.toCssHex()
    val onBackground = colorScheme.onBackground.toCssHex()
    val errorColor = colorScheme.error.toCssHex()
    val onErrorColor = colorScheme.onError.toCssHex()
    val outlineColor = colorScheme.outline.toCssHex()
    val lineColor = colorScheme.onSurfaceVariant.toCssHex()
    val viewport = when {
        fitToHeight -> "width=device-width, initial-scale=1"
        fitToWidth -> "width=640"
        else -> "width=1024"
    }
    val fitCss = if (fitToWidth) {
        """
                .mermaid {
                    box-sizing: border-box;
                    width: 100%;
                    min-width: 0;
                    max-width: 100%;
                }
                .mermaid svg {
                    max-width: 100%;${if (fitToHeight) " width: 100%; height: auto; display: block;" else " height: auto;"}
                }
        """.trimIndent()
    } else {
        ""
    }

    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="${viewport}">
            <script src="${WEB_VIEW_ASSET_URL}/html/mermaid.min.js"></script>
            <style>
                body {
                    margin: 0;
                    padding: 0;
                    display: flex;
                    justify-content: center;
                    background-color: ${background};
                }
                .mermaid {
                    padding: 8px;
                    width: fit-content;
                    min-width: 100%;
                }
                .mermaid svg {
                    background: transparent !important;
                }
                ${fitCss}
            </style>
        </head>
        <body>
            <pre class="mermaid">
                ${code.escapeHtml()}
            </pre>
            <script>
              mermaid.initialize({
                    startOnLoad: true,
                    securityLevel: 'strict',
                    theme: 'base',
                    themeVariables: {
                        primaryColor: '${primaryColor}',
                        primaryTextColor: '${onPrimary}',
                        primaryBorderColor: '${outlineColor}',

                        secondaryColor: '${secondaryColor}',
                        secondaryTextColor: '${onSecondary}',
                        secondaryBorderColor: '${outlineColor}',

                        tertiaryColor: '${tertiaryColor}',
                        tertiaryTextColor: '${onTertiary}',
                        tertiaryBorderColor: '${outlineColor}',

                        background: '${background}',
                        mainBkg: '${primaryColor}',
                        secondBkg: '${secondaryColor}',

                        lineColor: '${lineColor}',
                        textColor: '${onBackground}',

                        nodeBkg: '${surface}',
                        nodeBorder: '${outlineColor}',
                        clusterBkg: '${surface}',
                        clusterBorder: '${outlineColor}',

                        actorBorder: '${outlineColor}',
                        actorBkg: '${surface}',
                        actorTextColor: '${onBackground}',
                        actorLineColor: '${lineColor}',

                        taskBorderColor: '${outlineColor}',
                        taskBkgColor: '${primaryColor}',
                        taskTextLightColor: '${onPrimary}',
                        taskTextDarkColor: '${onBackground}',

                        labelColor: '${onBackground}',
                        errorBkgColor: '${errorColor}',
                        errorTextColor: '${onErrorColor}'
                    }
              });

              window.exportSvgToPng = function() {
                try {
                    const svgElement = document.querySelector('.mermaid svg');
                    if (!svgElement) {
                        AndroidInterface.exportImage('');
                        return;
                    }

                    const canvas = document.createElement('canvas');
                    const ctx = canvas.getContext('2d');

                    const svgRect = svgElement.getBoundingClientRect();
                    const width = svgRect.width;
                    const height = svgRect.height;

                    const scaleFactor = window.devicePixelRatio * 2;
                    canvas.width = width * scaleFactor;
                    canvas.height = height * scaleFactor;

                    const svgXml = new XMLSerializer().serializeToString(svgElement);
                    const svgBase64 = btoa(unescape(encodeURIComponent(svgXml)));

                    const img = new Image();
                    img.onload = function() {
                        ctx.fillStyle = '${background}';
                        ctx.fillRect(0, 0, canvas.width, canvas.height);
                        ctx.drawImage(img, 0, 0, canvas.width, canvas.height);

                        ctx.font = '14px Arial';
                        ctx.fillStyle = '${onBackground}';
                        ctx.fillText('rikka-ai.com', 20, canvas.height - 10);

                        const pngBase64 = canvas.toDataURL('image/png').split(',')[1];
                        AndroidInterface.exportImage(pngBase64);
                    };
                    img.onerror = function(e) {
                        AndroidInterface.exportImage('');
                    }
                    img.src = 'data:image/svg+xml;base64,' + svgBase64;
                } catch (e) {
                    AndroidInterface.exportImage('');
                }
              };
              window.reportMermaidHeight = function() {
                try {
                    const root = document.querySelector('.mermaid');
                    if (!root) return;
                    const svg = root.querySelector('svg');
                    let height = 0;
                    if (svg) {
                        const rect = svg.getBoundingClientRect();
                        height = Math.max(height, rect.height, svg.scrollHeight || 0);
                        try { height = Math.max(height, svg.getBBox().height * (rect.width / Math.max(svg.getBBox().width, 1))); } catch (e) {}
                    }
                    height = Math.max(height, root.getBoundingClientRect().height, root.scrollHeight || 0, document.body.scrollHeight || 0);
                    if (height > 0 && typeof AndroidInterface !== 'undefined' && AndroidInterface.reportHeight) {
                        AndroidInterface.reportHeight(Math.ceil(height + 20));
                    }
                } catch (e) {}
              };
              window.addEventListener('load', function() {
                window.reportMermaidHeight();
                setTimeout(window.reportMermaidHeight, 100);
                setTimeout(window.reportMermaidHeight, 400);
              });
            </script>
        </body>
        </html>
    """.trimIndent()
}
