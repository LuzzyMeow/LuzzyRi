package me.rerere.rikkahub.ui.pages.extensions.workspace

import me.rerere.workspace.WorkspaceFileEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceFileTypeTest {
    @Test
    fun classifiesPreviewFormats() {
        val expected = mapOf(
            "notes.md" to WorkspaceFileType.TEXT,
            "photo.HeIC" to WorkspaceFileType.IMAGE,
            "report.pdf" to WorkspaceFileType.PDF,
            "letter.docx" to WorkspaceFileType.WORD,
            "legacy.doc" to WorkspaceFileType.WORD,
            "book.xlsx" to WorkspaceFileType.SPREADSHEET,
            "book.xls" to WorkspaceFileType.SPREADSHEET,
            "slides.pptx" to WorkspaceFileType.PRESENTATION,
            "slides.ppt" to WorkspaceFileType.PRESENTATION,
            "song.flac" to WorkspaceFileType.AUDIO,
            "movie.mkv" to WorkspaceFileType.VIDEO,
            "archive.zip" to WorkspaceFileType.ARCHIVE,
            "bundle.tar" to WorkspaceFileType.ARCHIVE,
            "bundle.tar.gz" to WorkspaceFileType.ARCHIVE,
            "bundle.tgz" to WorkspaceFileType.ARCHIVE,
            "data.gz" to WorkspaceFileType.ARCHIVE,
            "data.bz2" to WorkspaceFileType.ARCHIVE,
            "data.xz" to WorkspaceFileType.ARCHIVE,
            "pack.7z" to WorkspaceFileType.ARCHIVE,
            "pack.rar" to WorkspaceFileType.ARCHIVE,
            "app.jar" to WorkspaceFileType.ARCHIVE,
            "app.apk" to WorkspaceFileType.ARCHIVE,
            "package.whl" to WorkspaceFileType.ARCHIVE,
            "old.XZ" to WorkspaceFileType.ARCHIVE,
            "noextension" to WorkspaceFileType.OTHER,
        )
        expected.forEach { (name, type) ->
            assertEquals(name, type, WorkspaceFileEntry(name, name, false, 0, 0).detectFileType())
            assertEquals(name, type, name.previewFileType())
        }
    }

    @Test
    fun csvAndTsvRouteToSpreadsheet() {
        assertEquals(WorkspaceFileType.SPREADSHEET, "data.csv".previewFileType())
        assertEquals(WorkspaceFileType.SPREADSHEET, "data.tsv".previewFileType())
    }
}
