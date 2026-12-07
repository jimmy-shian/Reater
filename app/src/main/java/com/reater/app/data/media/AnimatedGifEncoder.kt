package com.reater.app.data.media

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Arrays

object AnimatedGifEncoder {

    data class Frame(
        val pixels: IntArray,
        val delayMs: Int
    )

    fun encode(frames: List<Frame>, width: Int, height: Int, outFile: File): Boolean {
        if (frames.isEmpty() || width <= 0 || height <= 0) return false
        return try {
            outFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(outFile), 32768).use { out ->
                encodeToStream(frames, width, height, out)
            }
            outFile.exists() && outFile.length() > 64L
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            false
        }
    }

    fun encodeToStream(frames: List<Frame>, width: Int, height: Int, out: OutputStream) {
        val (palette, lut) = buildPaletteAndLut(frames)
        val indexed = ByteArray(width * height)

        out.write(byteArrayOf('G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte()))
        writeShortLE(out, width)
        writeShortLE(out, height)
        out.write(0xF7)
        out.write(0x00)
        out.write(0x00)
        out.write(palette)

        out.write(
            byteArrayOf(
                0x21, 0xFF.toByte(), 0x0B,
                'N'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte(), 'S'.code.toByte(),
                'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(),
                '2'.code.toByte(), '.'.code.toByte(), '0'.code.toByte(),
                0x03, 0x01, 0x00, 0x00, 0x00
            )
        )

        val lzw = LzwEncoder()
        for (frame in frames) {
            val pixels = frame.pixels
            val count = minOf(pixels.size, indexed.size)
            for (i in 0 until count) {
                val p = pixels[i]
                val key = (((p ushr 16) and 0xF8) shl 7) or (((p ushr 8) and 0xF8) shl 2) or ((p and 0xF8) ushr 3)
                indexed[i] = lut[key]
            }
            val delayCs = (frame.delayMs / 10).coerceIn(2, 65535)
            out.write(0x21)
            out.write(0xF9)
            out.write(0x04)
            out.write(0x04)
            writeShortLE(out, delayCs)
            out.write(0x00)
            out.write(0x00)

            out.write(0x2C)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeShortLE(out, width)
            writeShortLE(out, height)
            out.write(0x00)

            lzw.encode(indexed, 8, out)
        }
        out.write(0x3B)
        out.flush()
    }

    private fun writeShortLE(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private class ColorBox(val entries: IntArray, val start: Int, val end: Int, val hist: IntArray) {
        var rMin = 31; var rMax = 0
        var gMin = 31; var gMax = 0
        var bMin = 31; var bMax = 0
        var population = 0L

        init {
            for (i in start until end) {
                val c = entries[i]
                val r = (c ushr 10) and 31
                val g = (c ushr 5) and 31
                val b = c and 31
                if (r < rMin) rMin = r
                if (r > rMax) rMax = r
                if (g < gMin) gMin = g
                if (g > gMax) gMax = g
                if (b < bMin) bMin = b
                if (b > bMax) bMax = b
                population += hist[c]
            }
        }

        val count: Int get() = end - start
        val maxRange: Int get() = maxOf(rMax - rMin, gMax - gMin, bMax - bMin)
        val priority: Long get() = maxRange.toLong() * population

        fun split(): Pair<ColorBox, ColorBox> {
            val rSpan = rMax - rMin
            val gSpan = gMax - gMin
            val bSpan = bMax - bMin
            val channel = when {
                rSpan >= gSpan && rSpan >= bSpan -> 0
                gSpan >= bSpan -> 1
                else -> 2
            }
            val slice = entries.copyOfRange(start, end)
            val boxed = Array(slice.size) { slice[it] }
            boxed.sortWith { a, b ->
                val va = when (channel) {
                    0 -> (a ushr 10) and 31
                    1 -> (a ushr 5) and 31
                    else -> a and 31
                }
                val vb = when (channel) {
                    0 -> (b ushr 10) and 31
                    1 -> (b ushr 5) and 31
                    else -> b and 31
                }
                va - vb
            }
            for (i in boxed.indices) entries[start + i] = boxed[i]

            val half = population / 2L
            var acc = 0L
            var mid = start + 1
            for (i in start until end - 1) {
                acc += hist[entries[i]]
                if (acc >= half) {
                    mid = i + 1
                    break
                }
            }
            return Pair(ColorBox(entries, start, mid, hist), ColorBox(entries, mid, end, hist))
        }

        fun averageRgb(): Triple<Int, Int, Int> {
            var rSum = 0L; var gSum = 0L; var bSum = 0L; var total = 0L
            for (i in start until end) {
                val c = entries[i]
                val w = hist[c].toLong()
                rSum += (((c ushr 10) and 31) * 255 / 31) * w
                gSum += (((c ushr 5) and 31) * 255 / 31) * w
                bSum += ((c and 31) * 255 / 31) * w
                total += w
            }
            if (total <= 0L) return Triple(0, 0, 0)
            return Triple(
                (rSum / total).toInt().coerceIn(0, 255),
                (gSum / total).toInt().coerceIn(0, 255),
                (bSum / total).toInt().coerceIn(0, 255)
            )
        }
    }

    private fun buildPaletteAndLut(frames: List<Frame>): Pair<ByteArray, ByteArray> {
        val hist = IntArray(32768)
        val frameStep = maxOf(1, frames.size / 24)
        for (fi in frames.indices step frameStep) {
            val px = frames[fi].pixels
            val pixStep = if (px.size > 100_000) 2 else 1
            var i = 0
            while (i < px.size) {
                val p = px[i]
                val key = (((p ushr 16) and 0xF8) shl 7) or (((p ushr 8) and 0xF8) shl 2) or ((p and 0xF8) ushr 3)
                hist[key]++
                i += pixStep
            }
        }

        var distinct = 0
        for (c in 0 until 32768) if (hist[c] > 0) distinct++
        val entries = IntArray(distinct)
        var pos = 0
        for (c in 0 until 32768) if (hist[c] > 0) entries[pos++] = c

        val palette = ByteArray(256 * 3)
        val lut = ByteArray(32768)
        if (distinct == 0) return Pair(palette, lut)

        val boxes = ArrayList<ColorBox>(256)
        boxes.add(ColorBox(entries, 0, distinct, hist))
        while (boxes.size < 256) {
            var bestIdx = -1
            var bestPrio = -1L
            for (i in boxes.indices) {
                val b = boxes[i]
                if (b.count > 1 && b.maxRange > 0 && b.priority > bestPrio) {
                    bestPrio = b.priority
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val target = boxes.removeAt(bestIdx)
            val (left, right) = target.split()
            boxes.add(left)
            boxes.add(right)
        }

        val palR = IntArray(boxes.size)
        val palG = IntArray(boxes.size)
        val palB = IntArray(boxes.size)
        val seen = BooleanArray(32768)
        for (i in boxes.indices) {
            val box = boxes[i]
            val (r, g, b) = box.averageRgb()
            palette[i * 3] = r.toByte()
            palette[i * 3 + 1] = g.toByte()
            palette[i * 3 + 2] = b.toByte()
            palR[i] = r
            palG[i] = g
            palB[i] = b
            for (j in box.start until box.end) {
                val c = box.entries[j]
                lut[c] = i.toByte()
                seen[c] = true
            }
        }

        for (c in 0 until 32768) {
            if (seen[c]) continue
            val r = ((c ushr 10) and 31) * 255 / 31
            val g = ((c ushr 5) and 31) * 255 / 31
            val b = (c and 31) * 255 / 31
            var bestI = 0
            var bestD = Int.MAX_VALUE
            for (i in boxes.indices) {
                val dr = r - palR[i]
                val dg = g - palG[i]
                val db = b - palB[i]
                val d = dr * dr + dg * dg + db * db
                if (d < bestD) {
                    bestD = d
                    bestI = i
                }
            }
            lut[c] = bestI.toByte()
        }

        return Pair(palette, lut)
    }

    private class LzwEncoder {
        private val hashSize = 5003
        private val htab = IntArray(hashSize)
        private val codetab = IntArray(hashSize)
        private val block = ByteArray(256)
        private var blockCount = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun encode(pixels: ByteArray, minCodeSize: Int, out: OutputStream) {
            out.write(minCodeSize)
            blockCount = 0
            bitBuf = 0
            bitCount = 0

            val clearCode = 1 shl minCodeSize
            val eofCode = clearCode + 1
            var nextCode = eofCode + 1
            var codeSize = minCodeSize + 1
            var maxCode = (1 shl codeSize) - 1

            Arrays.fill(htab, -1)
            writeBits(clearCode, codeSize, out)

            if (pixels.isEmpty()) {
                writeBits(eofCode, codeSize, out)
                flushBits(out)
                flushBlock(out)
                out.write(0)
                return
            }

            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until pixels.size) {
                val suffix = pixels[i].toInt() and 0xFF
                val fcode = (suffix shl 12) or prefix
                var idx = (suffix shl 4) xor prefix
                if (idx >= hashSize) idx %= hashSize
                var found = false
                if (htab[idx] == fcode) {
                    prefix = codetab[idx]
                    found = true
                } else if (htab[idx] >= 0) {
                    val disp = if (idx == 0) 1 else hashSize - idx
                    while (true) {
                        idx -= disp
                        if (idx < 0) idx += hashSize
                        if (htab[idx] == fcode) {
                            prefix = codetab[idx]
                            found = true
                            break
                        }
                        if (htab[idx] < 0) break
                    }
                }
                if (!found) {
                    writeBits(prefix, codeSize, out)
                    prefix = suffix
                    if (nextCode < 4096) {
                        codetab[idx] = nextCode
                        htab[idx] = fcode
                        nextCode++
                        if (nextCode > maxCode + 1 && codeSize < 12) {
                            codeSize++
                            maxCode = (1 shl codeSize) - 1
                        }
                    } else {
                        writeBits(clearCode, codeSize, out)
                        Arrays.fill(htab, -1)
                        nextCode = eofCode + 1
                        codeSize = minCodeSize + 1
                        maxCode = (1 shl codeSize) - 1
                    }
                }
            }

            writeBits(prefix, codeSize, out)
            writeBits(eofCode, codeSize, out)
            flushBits(out)
            flushBlock(out)
            out.write(0)
        }

        private fun writeBits(code: Int, bits: Int, out: OutputStream) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += bits
            while (bitCount >= 8) {
                block[blockCount++] = (bitBuf and 0xFF).toByte()
                if (blockCount == 255) flushBlock(out)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        private fun flushBits(out: OutputStream) {
            if (bitCount > 0) {
                block[blockCount++] = (bitBuf and 0xFF).toByte()
                if (blockCount == 255) flushBlock(out)
                bitBuf = 0
                bitCount = 0
            }
        }

        private fun flushBlock(out: OutputStream) {
            if (blockCount > 0) {
                out.write(blockCount)
                out.write(block, 0, blockCount)
                blockCount = 0
            }
        }
    }
}
