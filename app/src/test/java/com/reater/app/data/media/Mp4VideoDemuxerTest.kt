package com.reater.app.data.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class Mp4VideoDemuxerTest {

    @Test
    fun convertsAvccLengthPrefixedNalsToAnnexB() {
        val avcc = byteArrayOf(
            0, 0, 0, 3, 0x67, 0x4D, 0x40,
            0, 0, 0, 2, 0x68, 0xEB.toByte()
        )
        val out = ByteBuffer.allocate(64)
        val written = Mp4VideoDemuxer.avccToAnnexB(avcc, 4, out)
        assertEquals(13, written)
        val result = ByteArray(written)
        out.flip()
        out.get(result)
        assertArrayEquals(
            byteArrayOf(
                0, 0, 0, 1, 0x67, 0x4D, 0x40,
                0, 0, 0, 1, 0x68, 0xEB.toByte()
            ),
            result
        )
    }
}
