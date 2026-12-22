package me.rerere.ai.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageEncodeCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun cache_round_trip_and_key_invalidation_preserve_cached_bytes() {
        ImageEncodeCache.init(temporaryFolder.newFolder("cache"))
        val compressedImage = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 3, 0xff.toByte(), 0xd9.toByte())
        ImageEncodeCache.put("source|mtime|size|quality", compressedImage)

        val cached = ImageEncodeCache.get("source|mtime|size|quality")
        assertNotNull(cached)
        assertArrayEquals(compressedImage, cached!!.readBytes())
        assertNull(ImageEncodeCache.get("source|changed-mtime|size|quality"))
    }
}
