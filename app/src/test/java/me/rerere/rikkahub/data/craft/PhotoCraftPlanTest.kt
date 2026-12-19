package me.rerere.rikkahub.data.craft

import kotlinx.serialization.json.Json
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCraftPlanTest {
    private fun app(): CraftApp = CraftApp(
        id = CraftApps.PHOTOCRAFT,
        name = "PhotoCraft",
        adapter = CraftAdapter.Photo,
        scriptMode = CraftScriptMode.Argv,
        cli = "photocraft-cli",
        archiveEntry = "bin/photocraft-cli",
        version = "0.24.5",
        formatsRead = listOf("pcraft", "psd", "png", "jpg", "tif", "webp", "exr"),
        formatsWrite = listOf("pcraft", "psd", "png", "jpg", "tif", "webp", "exr"),
    )

    @Test
    fun `plain format conversion uses the convert subcommand`() {
        val plan = buildPhotoCraftConvertPlan(
            app(), "/workspace/in.psd", "/workspace/out.png",
            PhotoCraftConvertOptions(format = "png", quality = null),
        )
        assertTrue(plan is PhotoCraftConvertPlan.Convert)
        val args = (plan as PhotoCraftConvertPlan.Convert).args
        assertEquals(listOf("convert", "/workspace/in.psd", "/workspace/out.png", "--format", "png"), args)
    }

    @Test
    fun `resize and colorspace become engine commands`() {
        val plan = buildPhotoCraftConvertPlan(
            app(), "/workspace/in.png", "/workspace/out.jpg",
            PhotoCraftConvertOptions(
                quality = 88,
                width = 1920,
                height = 1080,
                colorspace = "grayscale",
                resample = "lanczos",
            ),
        )
        assertTrue(plan is PhotoCraftConvertPlan.Run)
        val run = plan as PhotoCraftConvertPlan.Run
        assertEquals(listOf("image.imageSize", "image.mode.grayscale"), run.commands.map { it.id })
        assertTrue(run.extraOutputArgs.containsAll(listOf("--quality", "88")))
        val argv = buildPhotoCraftArgs(app(), run.commands, "/workspace/in.png", "/workspace/out.jpg", run.extraOutputArgs)
        assertEquals("run", argv.first())
        assertTrue(argv.windowed(2).any { it == listOf("--out", "/workspace/out.jpg") })
    }

    @Test
    fun `quality is rejected for formats that do not use it`() {
        assertThrows(IllegalArgumentException::class.java) {
            buildPhotoCraftConvertPlan(
                app(), "/workspace/in.png", "/workspace/out.png",
                PhotoCraftConvertOptions(quality = 90),
            )
        }
    }

    @Test
    fun `batch args quote workspace paths and optional flags`() {
        val args = buildPhotoCraftBatchArgs(
            app(),
            "/workspace/actions.json",
            PhotoCraftBatchOptions(
                inputDir = "/workspace/raw",
                outputDir = "/workspace/graded",
                recursive = true,
                format = "jpg",
                quality = 80,
            ),
        )
        assertEquals("batch", args.first())
        assertTrue(args.windowed(2).any { it == listOf("--actions", "/workspace/actions.json") })
        assertTrue(args.windowed(2).any { it == listOf("--in", "/workspace/raw") })
        assertTrue(args.windowed(2).any { it == listOf("--out", "/workspace/graded") })
        assertTrue(args.contains("--recursive"))
        assertTrue(args.windowed(2).any { it == listOf("--quality", "80") })
        assertThrows(IllegalArgumentException::class.java) {
            buildPhotoCraftBatchArgs(
                app(),
                "/workspace/actions.json",
                PhotoCraftBatchOptions(inputDir = "/etc", outputDir = "/workspace/graded"),
            )
        }
    }

    @Test
    fun `bundled manifest points PhotoCraft at the verified 0_24_5 archives`() {
        val file = listOf(
            File("src/main/assets/craft/manifest.json"),
            File("app/src/main/assets/craft/manifest.json"),
        ).first { it.isFile }
        val manifest = Json { ignoreUnknownKeys = true }
            .decodeFromString<CraftManifest>(file.readText())
        manifest.validate()
        val photo = manifest.apps.first { it.id == CraftApps.PHOTOCRAFT }
        assertEquals("0.24.5", photo.version)
        assertEquals(listOf("info", "convert", "batch"), photo.commonCommands)
        assertEquals("bin/photocraft-cli", photo.archiveEntry)
        val arm = photo.assets.getValue("arm64-v8a")
        val x64 = photo.assets.getValue("x86_64")
        assertEquals(199_564_501L, arm.size)
        assertEquals(208_173_237L, x64.size)
        assertEquals(
            "14750853" + "50211b102e0ff2530d36fc400df581581304dd41acb9366a0de075bf",
            arm.sha256,
        )
        assertEquals(
            "b7697f9eda3fd40eaf834f32eea0e249a0d0161e0e507ae8d7bee46bd7dc7815",
            x64.sha256,
        )
    }
}
