package me.rerere.rikkahub.ui.pages.webview

import me.rerere.rikkahub.ui.pages.bilibili.isBilibiliLoginHost
import me.rerere.ui.webview.WEB_VIEW_BASE_URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSurfaceTest {
    @Test
    fun loginStatusUsesOnlyTheExpectedSite() {
        assertTrue(isBilibiliLoginHost("passport.bilibili.com"))
        assertTrue(isBilibiliLoginHost("b23.tv"))
        assertFalse(isBilibiliLoginHost("bilibili.com.example.org"))
        assertFalse(isBilibiliLoginHost("notbilibili.com"))
    }

    @Test
    fun externalActionsExcludeLocalPreviewsAndNonWebContent() {
        assertNull(externalPageUrl(null))
        assertNull(externalPageUrl("$WEB_VIEW_BASE_URL/page"))
        assertNull(externalPageUrl("about:blank"))
        assertNull(externalPageUrl("file:///preview.html"))
        assertNull(externalPageUrl("https://sample@example.org/"))
        assertEquals("example.org", externalPageUrl("https://example.org/article?section=2")?.host)
    }
}
