package me.rerere.rikkahub.ui.pages.note

import org.junit.Assert.assertEquals
import org.junit.Test

class AntheiaNoteStyleTest {
    @Test
    fun `inline latex renders common formulas as unicode`() {
        assertEquals("h(t) = h₀ eᵏᵗ", prettifyInlineLatex("h(t) = h_0 e^{kt}"))
        assertEquals("∫₀ᵀ λ(t) dt", prettifyInlineLatex("\\int_0^T \\lambda(t) dt"))
        assertEquals("α ≤ β", prettifyInlineLatex("\\alpha \\le \\beta"))
        assertEquals("a/b", prettifyInlineLatex("\\frac{a}{b}"))
    }

    @Test
    fun `unknown latex falls back to original source`() {
        val source = "\\begin{matrix}a\\end{matrix}"
        assertEquals(source, prettifyInlineLatex(source))
    }
}
