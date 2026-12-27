package me.rerere.rikkahub.ui.pages.bilibili

import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.bilibili.BilibiliDataSource
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val BILIBILI_LOGIN_URL = "https://passport.bilibili.com/login"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BilibiliLoginPage() {
    val navController = LocalNavController.current
    val repository: BilibiliDataSource = koinInject()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val loginTitle = stringResource(R.string.assistant_page_local_tools_bilibili_login)
    val loginSuccessText = stringResource(R.string.assistant_page_local_tools_bilibili_login_success)
    var completed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf(BILIBILI_LOGIN_URL.toHttpUrlOrNull()?.host.orEmpty()) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        scope.launch { repository.flushCookies() }
    }

    LaunchedEffect(repository, navController) {
        delay(1_200)
        while (!completed) {
            repository.flushCookies()
            val login = repository.loginState()
            if (login.loggedIn) {
                completed = true
                repository.flushCookies()
                toaster.show(message = loginSuccessText, type = ToastType.Success)
                navController.popBackStack()
                break
            }
            delay(2_500)
        }
    }

    Scaffold(
        topBar = {
            ReadingHeader(
                expanded = false,
                title = { Text(loginTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton() },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(host, style = MaterialTheme.typography.labelMedium)
                Text(
                    text = stringResource(
                        when {
                            loadFailed -> R.string.reading_web_error
                            loading -> R.string.reading_web_loading
                            else -> R.string.reading_login_wait
                        }
                    ),
                    color = if (loadFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (loading && !loadFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (loadFailed) {
                TextButton(onClick = { browser?.loadUrl(BILIBILI_LOGIN_URL) }) {
                    Text(stringResource(R.string.reading_web_retry))
                }
            }
            AndroidView(
                factory = { context ->
                    val webView = WebView(context)
                    webView.apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            useWideViewPort = true
                            loadWithOverviewMode = true
                        }
                        webViewClient = object : WebViewClient() {

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                loading = true
                                loadFailed = false
                                host = url?.toHttpUrlOrNull()?.host?.takeIf(::isBilibiliLoginHost).orEmpty()
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                loading = false
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) loadFailed = true
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame) loadFailed = true
                            }
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val target = request.url.toString()
                                val httpsUrl = target.toHttpUrlOrNull()
                                return httpsUrl == null || !httpsUrl.isHttps ||
                                    !isBilibiliLoginHost(httpsUrl.host)
                            }
                        }
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(webView, true)
                        }
                        browser = this
                        loadUrl(BILIBILI_LOGIN_URL)
                    }
                },
                onRelease = { webView ->
                    if (browser === webView) browser = null
                    webView.webViewClient = WebViewClient()
                    webView.stopLoading()
                    webView.loadUrl("about:blank")
                    webView.removeAllViews()
                    webView.destroy()
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}

internal fun isBilibiliLoginHost(host: String): Boolean =
    host == "bilibili.com" ||
        host.endsWith(".bilibili.com") ||
        host == "b23.tv" ||
        host.endsWith(".b23.tv")
