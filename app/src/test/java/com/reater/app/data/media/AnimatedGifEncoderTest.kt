package com.reater.app.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class AnimatedGifEncoderTest {

    @Test
    fun encodesValidMultiFrameGif89aDecodableByImageIO() {
        val w = 64
        val h = 48
        val colors = intArrayOf(
            0xFFFF2020.toInt(),
            0xFF20FF20.toInt(),
            0xFF2020FF.toInt(),
            0xFFFFFF20.toInt(),
            0xFF20FFFF.toInt()
        )
        val frames = colors.mapIndexed { idx, baseColor ->
            val pixels = IntArray(w * h) { i ->
                val x = i % w
                val y = i / w
                if ((x + y + idx * 5) % 16 < 8) baseColor else 0xFF181818.toInt()
            }
            AnimatedGifEncoder.Frame(pixels = pixels, delayMs = 80)
        }

        val baos = ByteArrayOutputStream()
        AnimatedGifEncoder.encodeToStream(frames, w, h, baos)
        val bytes = baos.toByteArray()

        assertTrue(bytes.size > 100)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))

        val readers = ImageIO.getImageReadersByFormatName("gif")
        assertTrue(readers.hasNext())
        val reader = readers.next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { iis ->
                reader.input = iis
                val count = reader.getNumImages(true)
                assertEquals(5, count)
                for (i in 0 until count) {
                    val img = reader.read(i)
                    assertEquals(w, img.width)
                    assertEquals(h, img.height)
                }
            }
        } finally {
            reader.dispose()
        }
    }
}
