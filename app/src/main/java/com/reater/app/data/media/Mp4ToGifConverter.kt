package com.reater.app.data.media

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.roundToInt

object Mp4ToGifConverter {

    @Volatile
    var lastError: String = ""
        private set

    fun convert(
        mp4File: File,
        gifFile: File,
        maxDimension: Int = 400,
        targetFps: Int = 10,
        maxFrames: Int = 150
    ): Boolean {
        if (!mp4File.exists() || mp4File.length() < 64L) {
            lastError = "input missing or too small"
            return false
        }
        lastError = ""

        val extractorOk = convertWithMediaExtractor(mp4File, gifFile, maxDimension, targetFps, maxFrames)
        if (extractorOk) return true
        return convertWithCustomDemuxer(mp4File, gifFile, maxDimension, targetFps, maxFrames)
    }

    private fun convertWithMediaExtractor(
        mp4File: File,
        gifFile: File,
        maxDimension: Int,
        targetFps: Int,
        maxFrames: Int
    ): Boolean {
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        return try {
            extractor = MediaExtractor().apply { setDataSource(mp4File.absolutePath) }
            var videoTrack = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    trackFormat = fmt
                    break
                }
            }
            if (videoTrack < 0 || trackFormat == null) {
                lastError = "extractor no video track (trackCount=${extractor.trackCount})"
                return false
            }

            extractor.selectTrack(videoTrack)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return false
            val rotation = if (trackFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                trackFormat.getInteger(MediaFormat.KEY_ROTATION)
            } else 0
            trackFormat.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            decoder = createSoftwareFirstDecoder(mime)
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()

            decodeAndEncode(
                decoder = decoder,
                rotation = rotation,
                gifFile = gifFile,
                maxDimension = maxDimension,
                targetFps = targetFps,
                maxFrames = maxFrames
            ) { inBuf ->
                val size = extractor.readSampleData(inBuf, 0)
                if (size < 0) null
                else {
                    val ptsUs = extractor.sampleTime
                    extractor.advance()
                    Pair(size, ptsUs)
                }
            }
        } catch (t: Throwable) {
            lastError = "extractor ${t.javaClass.simpleName}: ${t.message}"
            runCatching { gifFile.delete() }
            false
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun convertWithCustomDemuxer(
        mp4File: File,
        gifFile: File,
        maxDimension: Int,
        targetFps: Int,
        maxFrames: Int
    ): Boolean {
        var decoder: MediaCodec? = null
        var raf: RandomAccessFile? = null
        return try {
            val track = Mp4VideoDemuxer.parse(mp4File)
            if (track == null || track.samples.isEmpty()) {
                lastError = "custom demuxer failed to parse track"
                return false
            }

            val format = MediaFormat.createVideoFormat(track.mime, track.width, track.height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(track.csd0))
                setByteBuffer("csd-1", ByteBuffer.wrap(track.csd1))
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
            }

            decoder = createSoftwareFirstDecoder(track.mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            raf = RandomAccessFile(mp4File, "r")
            var sampleIndex = 0
            decodeAndEncode(
                decoder = decoder,
                rotation = track.rotation,
                gifFile = gifFile,
                maxDimension = maxDimension,
                targetFps = targetFps,
                maxFrames = maxFrames
            ) { inBuf ->
                if (sampleIndex >= track.samples.size) null
                else {
                    val sample = track.samples[sampleIndex++]
                    val len = Mp4VideoDemuxer.readSampleAnnexB(raf, sample, track.nalLengthSize, inBuf)
                    Pair(len, sample.ptsUs)
                }
            }
        } catch (t: Throwable) {
            lastError = "demuxer ${t.javaClass.simpleName}: ${t.message}"
            runCatching { gifFile.delete() }
            false
        } finally {
            runCatching { raf?.close() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
        }
    }

    private fun decodeAndEncode(
        decoder: MediaCodec,
        rotation: Int,
        gifFile: File,
        maxDimension: Int,
        targetFps: Int,
        maxFrames: Int,
        readNextSample: (ByteBuffer) -> Pair<Int, Long>?
    ): Boolean {
        val bufferInfo = MediaCodec.BufferInfo()
        val minIntervalUs = 1_000_000L / targetFps.coerceAtLeast(1)
        var inputDone = false
        var outputDone = false
        var lastSamplePtsUs = Long.MIN_VALUE
        var outW = 0
        var outH = 0
        val sampledPixels = ArrayList<IntArray>()
        val sampledPtsUs = ArrayList<Long>()
        var spinNoOutput = 0

        while (!outputDone) {
            if (!inputDone) {
                val inIdx = decoder.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = decoder.getInputBuffer(inIdx)
                    val next = if (inBuf != null) readNextSample(inBuf) else null
                    if (next == null) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else if (next.first > 0) {
                        decoder.queueInputBuffer(inIdx, 0, next.first, next.second, 0)
                    } else {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                    }
                }
            }

            val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 15_000L)
            when {
                outIdx >= 0 -> {
                    spinNoOutput = 0
                    val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    if (bufferInfo.size > 0 && sampledPixels.size < maxFrames) {
                        val ptsUs = bufferInfo.presentationTimeUs
                        val shouldSample = lastSamplePtsUs == Long.MIN_VALUE ||
                            (ptsUs - lastSamplePtsUs) >= (minIntervalUs - 5_000L)
                        if (shouldSample) {
                            val image = runCatching { decoder.getOutputImage(outIdx) }.getOrNull()
                            if (image != null) {
                                try {
                                    val rect = image.cropRect
                                    val srcW = rect.width()
                                    val srcH = rect.height()
                                    if (srcW > 0 && srcH > 0) {
                                        if (outW == 0 || outH == 0) {
                                            val rotSwapped = rotation == 90 || rotation == 270
                                            val effW = if (rotSwapped) srcH else srcW
                                            val effH = if (rotSwapped) srcW else srcH
                                            val scale = minOf(1.0, maxDimension.toDouble() / maxOf(effW, effH).toDouble())
                                            outW = (effW * scale).roundToInt().coerceAtLeast(2)
                                            outH = (effH * scale).roundToInt().coerceAtLeast(2)
                                        }
                                        sampledPixels.add(yuvImageToRgb(image, outW, outH, rotation))
                                        sampledPtsUs.add(ptsUs)
                                        lastSamplePtsUs = ptsUs
                                    }
                                } finally {
                                    image.close()
                                }
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if (eos || sampledPixels.size >= maxFrames) {
                        outputDone = true
                    }
                }
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (inputDone) {
                        spinNoOutput++
                        if (spinNoOutput > 80) outputDone = true
                    }
                }
            }
        }

        if (sampledPixels.isEmpty() || outW <= 0 || outH <= 0) {
            lastError = "decoded 0 frames (outW=$outW, outH=$outH)"
            return false
        }

        val defaultDelayMs = (1000 / targetFps.coerceAtLeast(1)).coerceIn(40, 200)
        val frames = ArrayList<AnimatedGifEncoder.Frame>(sampledPixels.size)
        for (i in sampledPixels.indices) {
            val delayMs = if (i + 1 < sampledPtsUs.size) {
                ((sampledPtsUs[i + 1] - sampledPtsUs[i]) / 1000L).toInt().coerceIn(30, 1000)
            } else if (i > 0) {
                ((sampledPtsUs[i] - sampledPtsUs[i - 1]) / 1000L).toInt().coerceIn(30, 1000)
            } else {
                defaultDelayMs
            }
            frames.add(AnimatedGifEncoder.Frame(sampledPixels[i], delayMs))
        }

        val encoded = AnimatedGifEncoder.encode(frames, outW, outH, gifFile)
        if (!encoded) {
            lastError = "AnimatedGifEncoder.encode returned false (frames=${frames.size}, ${outW}x${outH})"
        }
        return encoded
    }

    private fun createSoftwareFirstDecoder(mime: String): MediaCodec {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        val software = list.firstOrNull { info ->
            !info.isEncoder &&
                info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                (info.name.startsWith("c2.android.", ignoreCase = true) ||
                    info.name.startsWith("OMX.google.", ignoreCase = true))
        }
        if (software != null) {
            return runCatching { MediaCodec.createByCodecName(software.name) }
                .getOrElse { MediaCodec.createDecoderByType(mime) }
        }
        return MediaCodec.createDecoderByType(mime)
    }

    private fun yuvImageToRgb(image: Image, dstW: Int, dstH: Int, rotation: Int): IntArray {
        val rect = image.cropRect
        val srcW = rect.width()
        val srcH = rect.height()
        val left = rect.left
        val top = rect.top

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val out = IntArray(dstW * dstH)
        for (dy in 0 until dstH) {
            val rowOff = dy * dstW
            for (dx in 0 until dstW) {
                val sx: Int
                val sy: Int
                when (rotation) {
                    90 -> {
                        sx = (dy * srcW) / dstH
                        sy = ((dstW - 1 - dx) * srcH) / dstW
                    }
                    180 -> {
                        sx = ((dstW - 1 - dx) * srcW) / dstW
                        sy = ((dstH - 1 - dy) * srcH) / dstH
                    }
                    270 -> {
                        sx = ((dstH - 1 - dy) * srcW) / dstH
                        sy = (dx * srcH) / dstW
                    }
                    else -> {
                        sx = (dx * srcW) / dstW
                        sy = (dy * srcH) / dstH
                    }
                }
                val cx = (left + sx).coerceIn(left, rect.right - 1)
                val cy = (top + sy).coerceIn(top, rect.bottom - 1)

                val yIdx = cy * yRowStride + cx * yPixStride
                val uvX = cx ushr 1
                val uvY = cy ushr 1
                val uIdx = uvY * uRowStride + uvX * uPixStride
                val vIdx = uvY * vRowStride + uvX * vPixStride

                val y = (yBuf.get(yIdx).toInt() and 0xFF) - 16
                val u = (uBuf.get(uIdx).toInt() and 0xFF) - 128
                val v = (vBuf.get(vIdx).toInt() and 0xFF) - 128

                val y1192 = 1192 * maxOf(0, y)
                var r = (y1192 + 1634 * v) shr 10
                var g = (y1192 - 833 * v - 400 * u) shr 10
                var b = (y1192 + 2066 * u) shr 10
                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255

                out[rowOff + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }
}
