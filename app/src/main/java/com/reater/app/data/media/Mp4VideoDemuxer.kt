package com.reater.app.data.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal object Mp4VideoDemuxer {

    data class Sample(
        val offset: Long,
        val size: Int,
        val ptsUs: Long,
        val isSync: Boolean
    )

    data class VideoTrack(
        val mime: String,
        val width: Int,
        val height: Int,
        val rotation: Int,
        val csd0: ByteArray,
        val csd1: ByteArray,
        val nalLengthSize: Int,
        val samples: List<Sample>
    )

    fun parse(file: File): VideoTrack? {
        if (!file.exists() || file.length() < 32L) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val moov = findBox(bytes, 0, bytes.size, "moov") ?: return null
        var pos = moov.dataStart
        while (pos + 8 <= moov.end) {
            val box = readBoxHeader(bytes, pos, moov.end) ?: break
            if (box.type == "trak") {
                val track = parseTrak(bytes, box.dataStart, box.end)
                if (track != null) return track
            }
            pos = box.end
        }
        return null
    }

    fun avccToAnnexB(src: ByteArray, nalLengthSize: Int, dst: ByteBuffer): Int {
        dst.clear()
        var pos = 0
        var written = 0
        val lenSize = nalLengthSize.coerceIn(1, 4)
        while (pos + lenSize <= src.size) {
            var nalLen = 0
            for (i in 0 until lenSize) {
                nalLen = (nalLen shl 8) or (src[pos + i].toInt() and 0xFF)
            }
            pos += lenSize
            if (nalLen <= 0 || pos + nalLen > src.size) break
            if (dst.remaining() < 4 + nalLen) break
            dst.put(0)
            dst.put(0)
            dst.put(0)
            dst.put(1)
            dst.put(src, pos, nalLen)
            pos += nalLen
            written += 4 + nalLen
        }
        return written
    }

    fun readSampleAnnexB(raf: RandomAccessFile, sample: Sample, nalLengthSize: Int, dst: ByteBuffer): Int {
        val raw = ByteArray(sample.size)
        raf.seek(sample.offset)
        raf.readFully(raw)
        return avccToAnnexB(raw, nalLengthSize, dst)
    }

    private data class Box(val type: String, val dataStart: Int, val end: Int)

    private fun readBoxHeader(buf: ByteArray, start: Int, limit: Int): Box? {
        if (start + 8 > limit) return null
        val size32 = readUInt32(buf, start)
        val type = String(buf, start + 4, 4, Charsets.ISO_8859_1)
        val (headerLen, boxSize) = when (size32) {
            1L -> {
                if (start + 16 > limit) return null
                16 to readUInt64(buf, start + 8)
            }
            0L -> 8 to (limit - start).toLong()
            else -> 8 to size32
        }
        if (boxSize < headerLen || start + boxSize > limit) return null
        return Box(type, start + headerLen, (start + boxSize).toInt())
    }

    private fun findBox(buf: ByteArray, start: Int, end: Int, target: String): Box? {
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(buf, pos, end) ?: break
            if (box.type == target) return box
            pos = box.end
        }
        return null
    }

    private fun parseTrak(buf: ByteArray, start: Int, end: Int): VideoTrack? {
        val mdia = findBox(buf, start, end, "mdia") ?: return null
        val hdlr = findBox(buf, mdia.dataStart, mdia.end, "hdlr") ?: return null
        if (hdlr.dataStart + 12 > hdlr.end) return null
        val handlerType = String(buf, hdlr.dataStart + 8, 4, Charsets.ISO_8859_1)
        if (handlerType != "vide") return null

        val tkhd = findBox(buf, start, end, "tkhd")
        val rotation = if (tkhd != null) parseRotation(buf, tkhd.dataStart, tkhd.end) else 0

        val mdhd = findBox(buf, mdia.dataStart, mdia.end, "mdhd") ?: return null
        val timescale = parseTimescale(buf, mdhd.dataStart, mdhd.end)
        if (timescale <= 0L) return null

        val minf = findBox(buf, mdia.dataStart, mdia.end, "minf") ?: return null
        val stbl = findBox(buf, minf.dataStart, minf.end, "stbl") ?: return null

        val stsd = findBox(buf, stbl.dataStart, stbl.end, "stsd") ?: return null
        val avcInfo = parseAvcConfig(buf, stsd.dataStart, stsd.end) ?: return null

        val stsz = findBox(buf, stbl.dataStart, stbl.end, "stsz") ?: return null
        val sampleSizes = parseStsz(buf, stsz.dataStart, stsz.end)
        if (sampleSizes.isEmpty()) return null

        val stsc = findBox(buf, stbl.dataStart, stbl.end, "stsc") ?: return null
        val stco = findBox(buf, stbl.dataStart, stbl.end, "stco")
        val co64 = findBox(buf, stbl.dataStart, stbl.end, "co64")
        val chunkOffsets = when {
            stco != null -> parseStco(buf, stco.dataStart, stco.end)
            co64 != null -> parseCo64(buf, co64.dataStart, co64.end)
            else -> return null
        }
        val sampleOffsets = buildSampleOffsets(buf, stsc.dataStart, stsc.end, chunkOffsets, sampleSizes)
        if (sampleOffsets.size != sampleSizes.size) return null

        val stts = findBox(buf, stbl.dataStart, stbl.end, "stts") ?: return null
        val dtsList = parseStts(buf, stts.dataStart, stts.end, sampleSizes.size)

        val ctts = findBox(buf, stbl.dataStart, stbl.end, "ctts")
        val ctsList = if (ctts != null) parseCtts(buf, ctts.dataStart, ctts.end, sampleSizes.size) else null

        val stss = findBox(buf, stbl.dataStart, stbl.end, "stss")
        val syncSet = if (stss != null) parseStss(buf, stss.dataStart, stss.end) else null

        val rawPts = LongArray(sampleSizes.size) { i ->
            dtsList[i] + (ctsList?.getOrNull(i) ?: 0L)
        }
        val minPts = rawPts.minOrNull() ?: 0L
        val shift = if (minPts < 0L) -minPts else 0L

        val samples = ArrayList<Sample>(sampleSizes.size)
        for (i in sampleSizes.indices) {
            val ptsTicks = rawPts[i] + shift
            val ptsUs = (ptsTicks * 1_000_000L) / timescale
            val isSync = syncSet == null || syncSet.contains(i + 1)
            samples.add(
                Sample(
                    offset = sampleOffsets[i],
                    size = sampleSizes[i],
                    ptsUs = ptsUs,
                    isSync = isSync
                )
            )
        }

        return VideoTrack(
            mime = "video/avc",
            width = avcInfo.width,
            height = avcInfo.height,
            rotation = rotation,
            csd0 = avcInfo.csd0,
            csd1 = avcInfo.csd1,
            nalLengthSize = avcInfo.nalLengthSize,
            samples = samples
        )
    }

    private data class AvcConfig(
        val width: Int,
        val height: Int,
        val csd0: ByteArray,
        val csd1: ByteArray,
        val nalLengthSize: Int
    )

    private fun parseAvcConfig(buf: ByteArray, start: Int, end: Int): AvcConfig? {
        if (start + 16 > end) return null
        val entryBox = readBoxHeader(buf, start + 8, end) ?: return null
        if (entryBox.type != "avc1" && entryBox.type != "avc3") return null
        val entryData = entryBox.dataStart
        if (entryData + 78 > entryBox.end) return null
        val width = readUInt16(buf, entryData + 24)
        val height = readUInt16(buf, entryData + 26)
        val avcC = findBox(buf, entryData + 78, entryBox.end, "avcC") ?: return null
        val p0 = avcC.dataStart
        if (p0 + 7 > avcC.end) return null
        val nalLengthSize = (buf[p0 + 4].toInt() and 0x03) + 1
        var p = p0 + 5
        val numSps = buf[p++].toInt() and 0x1F
        val spsOut = ArrayList<Byte>()
        for (i in 0 until numSps) {
            if (p + 2 > avcC.end) return null
            val len = readUInt16(buf, p)
            p += 2
            if (p + len > avcC.end) return null
            spsOut.add(0); spsOut.add(0); spsOut.add(0); spsOut.add(1)
            for (k in 0 until len) spsOut.add(buf[p + k])
            p += len
        }
        if (p >= avcC.end) return null
        val numPps = buf[p++].toInt() and 0xFF
        val ppsOut = ArrayList<Byte>()
        for (i in 0 until numPps) {
            if (p + 2 > avcC.end) return null
            val len = readUInt16(buf, p)
            p += 2
            if (p + len > avcC.end) return null
            ppsOut.add(0); ppsOut.add(0); ppsOut.add(0); ppsOut.add(1)
            for (k in 0 until len) ppsOut.add(buf[p + k])
            p += len
        }
        if (spsOut.isEmpty() || ppsOut.isEmpty() || width <= 0 || height <= 0) return null
        return AvcConfig(
            width = width,
            height = height,
            csd0 = spsOut.toByteArray(),
            csd1 = ppsOut.toByteArray(),
            nalLengthSize = nalLengthSize
        )
    }

    private fun parseTimescale(buf: ByteArray, start: Int, end: Int): Long {
        if (start + 20 > end) return 0L
        val ver = buf[start].toInt() and 0xFF
        return if (ver == 1) {
            if (start + 24 > end) 0L else readUInt32(buf, start + 20)
        } else {
            readUInt32(buf, start + 12)
        }
    }

    private fun parseRotation(buf: ByteArray, start: Int, end: Int): Int {
        if (start + 4 > end) return 0
        val ver = buf[start].toInt() and 0xFF
        val matrixOff = start + if (ver == 1) 52 else 40
        if (matrixOff + 16 > end) return 0
        val a = readInt32(buf, matrixOff)
        val b = readInt32(buf, matrixOff + 4)
        val c = readInt32(buf, matrixOff + 12)
        val d = readInt32(buf, matrixOff + 16)
        return when {
            a == 0 && b > 0 && c < 0 && d == 0 -> 90
            a == 0 && b < 0 && c > 0 && d == 0 -> 270
            a < 0 && d < 0 -> 180
            else -> 0
        }
    }

    private fun parseStsz(buf: ByteArray, start: Int, end: Int): IntArray {
        if (start + 12 > end) return IntArray(0)
        val defaultSize = readUInt32(buf, start + 4).toInt()
        val count = readUInt32(buf, start + 8).toInt()
        if (count <= 0 || count > 100_000) return IntArray(0)
        if (defaultSize > 0) return IntArray(count) { defaultSize }
        if (start + 12 + count * 4 > end) return IntArray(0)
        return IntArray(count) { i -> readUInt32(buf, start + 12 + i * 4).toInt() }
    }

    private fun parseStco(buf: ByteArray, start: Int, end: Int): LongArray {
        if (start + 8 > end) return LongArray(0)
        val count = readUInt32(buf, start + 4).toInt()
        if (count <= 0 || start + 8 + count * 4 > end) return LongArray(0)
        return LongArray(count) { i -> readUInt32(buf, start + 8 + i * 4) }
    }

    private fun parseCo64(buf: ByteArray, start: Int, end: Int): LongArray {
        if (start + 8 > end) return LongArray(0)
        val count = readUInt32(buf, start + 4).toInt()
        if (count <= 0 || start + 8 + count * 8 > end) return LongArray(0)
        return LongArray(count) { i -> readUInt64(buf, start + 8 + i * 8) }
    }

    private fun buildSampleOffsets(
        buf: ByteArray,
        stscStart: Int,
        stscEnd: Int,
        chunkOffsets: LongArray,
        sampleSizes: IntArray
    ): LongArray {
        if (stscStart + 8 > stscEnd || chunkOffsets.isEmpty()) return LongArray(0)
        val entryCount = readUInt32(buf, stscStart + 4).toInt()
        if (entryCount <= 0 || stscStart + 8 + entryCount * 12 > stscEnd) return LongArray(0)
        val firstChunks = IntArray(entryCount)
        val samplesPerChunk = IntArray(entryCount)
        for (i in 0 until entryCount) {
            val base = stscStart + 8 + i * 12
            firstChunks[i] = readUInt32(buf, base).toInt()
            samplesPerChunk[i] = readUInt32(buf, base + 4).toInt()
        }
        val out = LongArray(sampleSizes.size)
        var sampleIdx = 0
        var stscIdx = 0
        for (chunkIdx in chunkOffsets.indices) {
            val chunkNum = chunkIdx + 1
            while (stscIdx + 1 < entryCount && firstChunks[stscIdx + 1] <= chunkNum) {
                stscIdx++
            }
            var off = chunkOffsets[chunkIdx]
            val spc = samplesPerChunk[stscIdx]
            for (j in 0 until spc) {
                if (sampleIdx >= sampleSizes.size) break
                out[sampleIdx] = off
                off += sampleSizes[sampleIdx]
                sampleIdx++
            }
        }
        return if (sampleIdx == sampleSizes.size) out else LongArray(0)
    }

    private fun parseStts(buf: ByteArray, start: Int, end: Int, totalSamples: Int): LongArray {
        val out = LongArray(totalSamples)
        if (start + 8 > end) return out
        val count = readUInt32(buf, start + 4).toInt()
        var idx = 0
        var dts = 0L
        for (i in 0 until count) {
            val base = start + 8 + i * 8
            if (base + 8 > end) break
            val sc = readUInt32(buf, base).toInt()
            val delta = readUInt32(buf, base + 4)
            for (j in 0 until sc) {
                if (idx >= totalSamples) break
                out[idx++] = dts
                dts += delta
            }
        }
        return out
    }

    private fun parseCtts(buf: ByteArray, start: Int, end: Int, totalSamples: Int): LongArray {
        val out = LongArray(totalSamples)
        if (start + 8 > end) return out
        val ver = buf[start].toInt() and 0xFF
        val count = readUInt32(buf, start + 4).toInt()
        var idx = 0
        for (i in 0 until count) {
            val base = start + 8 + i * 8
            if (base + 8 > end) break
            val sc = readUInt32(buf, base).toInt()
            val offset = if (ver == 1) readInt32(buf, base + 4).toLong() else readUInt32(buf, base + 4)
            for (j in 0 until sc) {
                if (idx >= totalSamples) break
                out[idx++] = offset
            }
        }
        return out
    }

    private fun parseStss(buf: ByteArray, start: Int, end: Int): Set<Int> {
        if (start + 8 > end) return emptySet()
        val count = readUInt32(buf, start + 4).toInt()
        val set = HashSet<Int>(count)
        for (i in 0 until count) {
            val base = start + 8 + i * 4
            if (base + 4 > end) break
            set.add(readUInt32(buf, base).toInt())
        }
        return set
    }

    private fun readUInt16(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

    private fun readInt32(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 24) or
            ((buf[off + 1].toInt() and 0xFF) shl 16) or
            ((buf[off + 2].toInt() and 0xFF) shl 8) or
            (buf[off + 3].toInt() and 0xFF)

    private fun readUInt32(buf: ByteArray, off: Int): Long =
        readInt32(buf, off).toLong() and 0xFFFFFFFFL

    private fun readUInt64(buf: ByteArray, off: Int): Long =
        (readUInt32(buf, off) shl 32) or readUInt32(buf, off + 4)
}
