package com.yourapp.gifmaker.engine.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GifEncoderJvmTest {
    @Test
    fun rgbaEncoderWritesGif89a320SquareAndStaysWithinBudgetForFlatFrames() {
        val width = 320
        val height = 320
        val frame = ByteArray(width * height * 4)
        var offset = 0
        while (offset < frame.size) {
            frame[offset] = 0x62
            frame[offset + 1] = 0x78
            frame[offset + 2] = 0x8A.toByte()
            frame[offset + 3] = 0xFF.toByte()
            offset += 4
        }
        val frames = List(60) { frame.copyOf() }
        val bytes = GifEncoderEngine().encodeRgbaFramesToBytes(
            frames,
            GifEncoderEngine.EncodeOptions(
                width = width,
                height = height,
                fps = 10,
                paletteColorCount = 16,
                ditherMode = GifEncoderEngine.DitherMode.NONE,
                ditherStrength = 0f
            )
        )
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        val encodedWidth = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
        val encodedHeight = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
        assertEquals(320, encodedWidth)
        assertEquals(320, encodedHeight)
        assertTrue("GIF exceeds 2,400,000-byte budget: ${bytes.size}", bytes.size <= 2_400_000)
        assertTrue(bytes.size > 20)
    }
}
