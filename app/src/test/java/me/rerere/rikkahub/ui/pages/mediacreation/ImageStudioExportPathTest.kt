package me.rerere.rikkahub.ui.pages.mediacreation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ImageStudioExportPathTest {
    @Test
    fun `share and gallery writes stay inside the app files directory`() {
        val root = File("build/tmp/image-studio-root")
        val nested = File(root, "media_creation/session/record/out_0.png")
        val siblingPrefix = File("build/tmp/image-studio-root-evil/out.png")
        val traversal = File(root, "media_creation/../../secret.png")

        assertTrue(ImageStudioExport.isInsideDirectory(root, root))
        assertTrue(ImageStudioExport.isInsideDirectory(root, nested))
        assertFalse(ImageStudioExport.isInsideDirectory(root, siblingPrefix))
        assertFalse(ImageStudioExport.isInsideDirectory(root, traversal))
    }
}
