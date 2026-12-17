package nl.top2000.radio2skipper.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/**
 * Streaming MPEG-1/2 Layer III frame framer + Android MediaCodec decoder.
 * Converts incoming Icecast MP3 chunks in real time into 8 kHz mono float32 PCM chunks.
 */
class LiveMp3PcmDecoder(
    private val onPcm8kMono: (FloatArray) -> Unit,
) {
    private var codec: MediaCodec? = null
    private var srcSampleRate = 48000
    private var srcChannels = 2
    private var pendingBytes = ByteArray(0)
    private var started = false
    private val bufferInfo = MediaCodec.BufferInfo()

    // Anti-aliasing Hann-windowed decimation filter state (prevents 4-24 kHz aliasing into 0-4 kHz!)
    private var resamplePhase = 0.0
    private var resampleTail = FloatArray(0)

    fun start(initialSampleRate: Int = 48000, initialChannels: Int = 2) {
        stop()
        srcSampleRate = initialSampleRate
        srcChannels = initialChannels
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, initialSampleRate, initialChannels)
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG)
        c.configure(format, null, null, 0)
        c.start()
        codec = c
        started = true
        pendingBytes = ByteArray(0)
        resamplePhase = 0.0
        resampleTail = FloatArray(0)
    }

    fun feedMp3Bytes(data: ByteArray, length: Int = data.size) {
        if (!started || length <= 0) return
        val combined = ByteArray(pendingBytes.size + length)
        System.arraycopy(pendingBytes, 0, combined, 0, pendingBytes.size)
        System.arraycopy(data, 0, combined, pendingBytes.size, length)

        var pos = 0
        val limit = combined.size

        while (pos + 4 <= limit) {
            val b0 = combined[pos].toInt() and 0xFF
            val b1 = combined[pos + 1].toInt() and 0xFF
            val b2 = combined[pos + 2].toInt() and 0xFF

            // Check 11-bit MP3 frame sync (0xFFE)
            if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) {
                pos += 1
                continue
            }

            val frameSize = computeMp3FrameLength(b1, b2)
            if (frameSize <= 0 || frameSize > 2880) {
                pos += 1
                continue
            }
            if (pos + frameSize > limit) {
                break // Wait for more bytes to complete this MP3 frame
            }

            // Verify next sync word when available to prevent false sync inside MP3 payload
            if (pos + frameSize + 2 <= limit) {
                val nb0 = combined[pos + frameSize].toInt() and 0xFF
                val nb1 = combined[pos + frameSize + 1].toInt() and 0xFF
                if (nb0 != 0xFF || (nb1 and 0xE0) != 0xE0) {
                    pos += 1
                    continue
                }
            }

            queueMp3Frame(combined, pos, frameSize)
            drainCodecOutputs()
            pos += frameSize
        }

        val rem = limit - pos
        pendingBytes = if (rem > 0) combined.copyOfRange(pos, limit) else ByteArray(0)
    }

    private fun queueMp3Frame(buf: ByteArray, offset: Int, size: Int) {
        val c = codec ?: return
        try {
            val inIdx = c.dequeueInputBuffer(5_000)
            if (inIdx >= 0) {
                val inBuf = c.getInputBuffer(inIdx) ?: return
                inBuf.clear()
                val copyLen = minOf(size, inBuf.remaining())
                inBuf.put(buf, offset, copyLen)
                c.queueInputBuffer(inIdx, 0, copyLen, 0L, 0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "MP3 queueInputBuffer error: ${e.message}")
        }
    }

    private fun drainCodecOutputs() {
        val c = codec ?: return
        val accumulated = ArrayList<FloatArray>()
        var totalSamples = 0

        try {
            while (true) {
                val outIdx = c.dequeueOutputBuffer(bufferInfo, 0)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val fmt = c.outputFormat
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = c.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val nFrames = shortBuf.remaining() / srcChannels
                            val mono = FloatArray(nFrames)
                            for (f in 0 until nFrames) {
                                var sum = 0f
                                for (ch in 0 until srcChannels) {
                                    sum += shortBuf.get().toInt() / 32768f
                                }
                                mono[f] = sum / srcChannels
                            }
                            val down = downsampleStreaming(mono)
                            if (down.isNotEmpty()) {
                                accumulated.add(down)
                                totalSamples += down.size
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                    }
                    else -> break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MP3 dequeueOutputBuffer error: ${e.message}")
        }

        if (totalSamples > 0) {
            val out = FloatArray(totalSamples)
            var p = 0
            for (arr in accumulated) {
                System.arraycopy(arr, 0, out, p, arr.size)
                p += arr.size
            }
            onPcm8kMono(out)
        }
    }

    private fun downsampleStreaming(mono: FloatArray): FloatArray {
        if (mono.isEmpty()) return FloatArray(0)
        val ratio = srcSampleRate.toDouble() / JingleDetector.SAMPLE_RATE.toDouble()
        if (ratio <= 1.05) return mono

        val combined = FloatArray(resampleTail.size + mono.size)
        System.arraycopy(resampleTail, 0, combined, 0, resampleTail.size)
        System.arraycopy(mono, 0, combined, resampleTail.size, mono.size)

        // Windowed low-pass averaging (half-width = ratio samples, triangular/Hann weights)
        val halfWin = kotlin.math.ceil(ratio).toInt().coerceAtLeast(2)
        val maxCenter = combined.size - halfWin - 1
        if (maxCenter <= halfWin) {
            resampleTail = combined
            return FloatArray(0)
        }

        val estOut = ((maxCenter / ratio) + 4).toInt().coerceAtLeast(1)
        val out = FloatArray(estOut)
        var outCount = 0

        var pos = if (resamplePhase < halfWin.toDouble()) halfWin.toDouble() else resamplePhase
        while (pos <= maxCenter) {
            val center = pos.toInt()
            var acc = 0.0
            var wSum = 0.0
            for (k in -halfWin..halfWin) {
                val dist = kotlin.math.abs((center + k) - pos) / (halfWin + 0.5)
                if (dist < 1.0) {
                    val w = 0.5 * (1.0 + kotlin.math.cos(kotlin.math.PI * dist))
                    acc += combined[center + k] * w
                    wSum += w
                }
            }
            if (outCount < out.size) {
                out[outCount++] = if (wSum > 0.0) (acc / wSum).toFloat() else combined[center]
            }
            pos += ratio
        }

        val consumed = (pos.toInt() - halfWin).coerceIn(0, combined.size)
        resampleTail = combined.copyOfRange(consumed, combined.size)
        resamplePhase = pos - consumed
        return out.copyOf(outCount)
    }

    fun stop() {
        started = false
        val c = codec
        codec = null
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
        pendingBytes = ByteArray(0)
    }

    companion object {
        private const val TAG = "LiveMp3PcmDecoder"

        private val BITRATES_V1_L3 = intArrayOf(
            0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0
        )
        private val BITRATES_V2_L3 = intArrayOf(
            0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
        )
        private val SAMPLERATES_V1 = intArrayOf(44100, 48000, 32000, 0)
        private val SAMPLERATES_V2 = intArrayOf(22050, 24000, 16000, 0)
        private val SAMPLERATES_V25 = intArrayOf(11025, 12000, 8000, 0)

        fun computeMp3FrameLength(b1: Int, b2: Int): Int {
            val versionBits = (b1 ushr 3) and 0x03
            val layerBits = (b1 ushr 1) and 0x03
            if (versionBits == 1 || layerBits != 1) return -1 // Only Layer III (MP3)

            val bitrateIdx = (b2 ushr 4) and 0x0F
            val sampleRateIdx = (b2 ushr 2) and 0x03
            val padding = (b2 ushr 1) and 0x01

            val bitrateKbps = if (versionBits == 3) BITRATES_V1_L3[bitrateIdx] else BITRATES_V2_L3[bitrateIdx]
            val sampleRate = when (versionBits) {
                3 -> SAMPLERATES_V1[sampleRateIdx]
                2 -> SAMPLERATES_V2[sampleRateIdx]
                0 -> SAMPLERATES_V25[sampleRateIdx]
                else -> 0
            }
            if (bitrateKbps <= 0 || sampleRate <= 0) return -1

            val coeff = if (versionBits == 3) 144 else 72
            return (coeff * bitrateKbps * 1000) / sampleRate + padding
        }
    }
}
