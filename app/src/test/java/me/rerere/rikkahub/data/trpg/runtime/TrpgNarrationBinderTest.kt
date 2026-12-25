package me.rerere.rikkahub.data.trpg.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgNarrationBinderTest {
    private val publicResult = """{"kind":"public-result","outcome":"resolved","playSeq":1}"""

    @Test
    fun `valid model prose is sanitized and bound to public facts`() {
        val binder = TrpgNarrationBinder()
        val envelope = binder.bind(
            candidateProse = "  你走进房间。\u0000  ",
            canonicalPublicResultJson = publicResult,
            actionText = "进入房间",
        )
        assertEquals(TrpgNarrationEnvelopeV1.MODE_MODEL, envelope.mode)
        assertNull(envelope.templateId)
        assertEquals("你走进房间。", envelope.body)
        assertEquals(
            TrpgDigests.publicResultDigest(publicResult).toHex(),
            envelope.publicFactsDigestHex,
        )
    }

    @Test
    fun `unsafe or oversized prose falls back to a bound local template`() {
        val binder = TrpgNarrationBinder()
        val unsafe = binder.bind(
            candidateProse = "<script>alert(1)</script>",
            canonicalPublicResultJson = publicResult,
            actionText = "打开箱子",
        )
        assertEquals(TrpgNarrationEnvelopeV1.MODE_FALLBACK, unsafe.mode)
        assertEquals("local-fallback-v1", unsafe.templateId)
        assertTrue(unsafe.body.contains("打开箱子"))
        assertEquals(
            TrpgDigests.publicResultDigest(publicResult).toHex(),
            unsafe.publicFactsDigestHex,
        )

        val oversized = binder.bind(
            candidateProse = "字".repeat(1_000),
            canonicalPublicResultJson = publicResult,
            actionText = "读取石碑",
        )
        assertEquals(TrpgNarrationEnvelopeV1.MODE_FALLBACK, oversized.mode)
        assertTrue(oversized.body.toByteArray().size <= TrpgRuntimeLimits.MAX_NARRATION_BYTES)
    }

    @Test
    fun `unknown fallback placeholder uses the built-in template`() {
        val binder = TrpgNarrationBinder()
        val envelope = binder.bind(
            candidateProse = null,
            canonicalPublicResultJson = publicResult,
            actionText = "等待",
            fallbackTemplate = TrpgNarrationTemplate("custom", "{{unknown}}"),
        )
        assertEquals("local-fallback-v1", envelope.templateId)
        assertTrue(envelope.body.contains("等待"))
    }

    @Test
    fun `sanitize strips bidi controls and bounds whitespace`() {
        val binder = TrpgNarrationBinder()
        val sanitized = binder.sanitize("A\u202eB\r\n\r\n\r\nC")
        assertEquals("AB\n\nC", sanitized)
    }
}
