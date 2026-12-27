package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.pages.extensions.workspace.isWorkspaceParent
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.search.SearchServiceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ReadingSettingsTest {
    @Test
    fun breadcrumbOnlyTargetsCompleteAncestorSegments() {
        assertEquals(true, isWorkspaceParent("docs/notes/current", "docs/notes"))
        assertEquals(true, isWorkspaceParent("docs", ""))
        assertEquals(false, isWorkspaceParent("docs/notes", "doc"))
        assertEquals(false, isWorkspaceParent("docs/notes", "docs/notes"))
        assertEquals(false, isWorkspaceParent("docs/../files", "docs/.."))
        assertEquals(false, isWorkspaceParent("", ""))
    }

    private val a = SearchServiceOptions.AnysearchOptions()
    private val b = SearchServiceOptions.AnysearchOptions()
    private val c = SearchServiceOptions.AnysearchOptions()
    private val settings = Settings(searchServices = listOf(a, b), searchServiceSelected = 1)

    @Test
    fun movingAddingAndDeletingOtherSearchServicesRetainsSelection() {
        val moved = settings.withSearchOrder(listOf(b, a))
        assertEquals(0, moved.searchServiceSelected)
        val added = moved.withSearchOrder(listOf(c, b, a))
        assertEquals(1, added.searchServiceSelected)
        assertEquals(0, added.withSearchOrder(listOf(b, a)).searchServiceSelected)
    }

    @Test
    fun removingSelectionChoosesFirstAndCannotRemoveLastService() {
        val remaining = settings.withSearchOrder(listOf(c, a))
        assertEquals(0, remaining.searchServiceSelected)
        assertSame(remaining, remaining.withSearchOrder(emptyList()))
    }

    @Test
    fun localThemeEditArchivesOriginalAndRejectsStaleOrInvalidChanges() {
        val theme = CustomTheme(name = "Ink", revision = 3)
        val original = settings.copy(customThemes = listOf(theme), themeId = theme.id)
        val edited = original.editReadingTheme(theme, "  Paper ", 1.25f)
        val next = edited.customThemes.single()
        assertEquals("Paper", next.name)
        assertEquals(4L, next.revision)
        assertEquals(theme.typography.copy(fontSizeScale = 1.25f), next.typography)
        assertEquals(theme, edited.themeRevisions.single().theme)
        assertSame(edited, edited.editReadingTheme(theme, "Old", 1f))
        assertSame(edited, edited.editReadingTheme(next, "", 1f))
        assertSame(edited, edited.editReadingTheme(next, "Other", Float.NaN))
        assertSame(edited, edited.editReadingTheme(next, "Other", 1.6f))
        assertSame(edited, edited.editReadingTheme(next, "Paper", 1.25f))
    }
}
