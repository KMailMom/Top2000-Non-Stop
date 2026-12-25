package nl.top2000.radio2skipper.audio

import nl.top2000.radio2skipper.model.JingleInfo
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class DetectionResult(
    val introScore: Float,
    val introName: String,
    val outroScore: Float,
    val outroName: String,
    val audioLevel: Float,
    val silenceMs: Int = 0,
)

data class JingleTemplate(
    val kind: String,
    val name: String,
    val durationSeconds: Float,
    val pattern: FloatArray, // flattened [nFrames * N_BANDS], already per-band centered + L2 normalized
    val nFrames: Int,
    val isCustom: Boolean = false,
    val visibleInList: Boolean = true,
) {
    fun toInfo() = JingleInfo(kind = kind, name = name, durationSeconds = durationSeconds, isCustom = isCustom)
}

/**
 * Pure-Kotlin 1-to-1 port of the Python Mel-spectrogram ZNCC jingle detector.
 * Runs at 8 kHz mono with <2% CPU on modern Android devices.
 */
class JingleDetector {

    private val introTemplates = mutableListOf<JingleTemplate>()
    private val outroTemplates = mutableListOf<JingleTemplate>()

    private var pcmTail = FloatArray(0)
    private var maxFrames = 400
    private var frameRing = ArrayList<FloatArray>()
    private var energyRing = ArrayList<Float>()

    private val fftRe = FloatArray(N_FFT)
    private val fftIm = FloatArray(N_FFT)

    @Synchronized
    fun clearTemplates() {
        introTemplates.clear()
        outroTemplates.clear()
        resetStreamState()
    }

    @Synchronized
    fun addTemplateFromPcm(
        kind: String,
        name: String,
        pcm8kMono: FloatArray,
        isCustom: Boolean = false,
    ): Boolean {
        val trimmed = trimSilence(pcm8kMono)
        val durSec = trimmed.size.toFloat() / SAMPLE_RATE

        // For longer intro jingles (>= 5.2s, like the 7.4s Radio 2 STER intro), use the clean
        // central melody (2.5s .. len - 1.4s). This strips leading DJ talk-over AND the trailing
        // fade-to-silence that otherwise triggers false positives on song endings / spot gaps.
        var usePcm = trimmed
        var useName = name
        if (kind == "intro" && durSec >= 5.2f) {
            val coreStart = (2.5f * SAMPLE_RATE).toInt().coerceIn(0, trimmed.size / 2)
            val coreEnd = (trimmed.size - (1.4f * SAMPLE_RATE).toInt()).coerceIn(coreStart, trimmed.size)
            if (coreEnd - coreStart >= (2.4f * SAMPLE_RATE).toInt()) {
                usePcm = trimmed.copyOfRange(coreStart, coreEnd)
                useName = "$name (kern)"
            }
        }
        return addSingleTemplate(kind, useName, usePcm, isCustom, showInList = true)
    }

    private fun addSingleTemplate(
        kind: String,
        name: String,
        pcm: FloatArray,
        isCustom: Boolean,
        showInList: Boolean,
    ): Boolean {
        val frames = computeLogMelFrames(pcm)
        if (frames.size < 10) return false

        val flat = FloatArray(frames.size * N_BANDS)
        for (t in frames.indices) {
            System.arraycopy(frames[t], 0, flat, t * N_BANDS, N_BANDS)
        }
        val norm = normalizePatchInPlace(flat, frames.size)
        if (norm < 1e-4f) return false

        val tpl = JingleTemplate(
            kind = kind,
            name = name,
            durationSeconds = pcm.size.toFloat() / SAMPLE_RATE,
            pattern = flat,
            nFrames = frames.size,
            isCustom = isCustom,
            visibleInList = showInList,
        )
        if (kind == "intro") introTemplates.add(tpl) else outroTemplates.add(tpl)
        val longest = max(
            introTemplates.maxOfOrNull { it.nFrames } ?: 250,
            outroTemplates.maxOfOrNull { it.nFrames } ?: 250,
        )
        maxFrames = longest + 160
        return true
    }

    @Synchronized
    fun listJingles(): List<JingleInfo> =
        introTemplates.filter { it.visibleInList }.map { it.toInfo() } +
            outroTemplates.filter { it.visibleInList }.map { it.toInfo() }

    @Synchronized
    fun resetStreamState() {
        pcmTail = FloatArray(0)
        frameRing.clear()
        energyRing.clear()
    }

    /** With [scoreTemplates] = false only the audio level and micro-silences are measured (saves battery). */
    @Synchronized
    fun processPcm(chunk: FloatArray, scoreTemplates: Boolean = true): DetectionResult {
        if (chunk.isEmpty()) {
            return DetectionResult(0f, "", 0f, "", 0f)
        }

        val combined = FloatArray(pcmTail.size + chunk.size)
        System.arraycopy(pcmTail, 0, combined, 0, pcmTail.size)
        System.arraycopy(chunk, 0, combined, pcmTail.size, chunk.size)

        val nNew = if (combined.size >= N_FFT) 1 + (combined.size - N_FFT) / HOP_LENGTH else 0
        var silenceFrames = 0
        if (nNew > 0) {
            for (f in 0 until nNew) {
                val offset = f * HOP_LENGTH
                val band = computeSingleFrame(combined, offset)
                frameRing.add(band)

                var sumSq = 0.0
                for (i in 0 until N_FFT) {
                    val v = combined[offset + i].toDouble()
                    sumSq += v * v
                }
                val fRms = sqrt(sumSq / N_FFT).toFloat()
                if (fRms < 0.015f) silenceFrames += 1
                energyRing.add(fRms)
            }
            val consumed = nNew * HOP_LENGTH
            pcmTail = combined.copyOfRange(consumed, combined.size)

            val excess = frameRing.size - maxFrames
            if (excess > 0) {
                frameRing.subList(0, excess).clear()
                energyRing.subList(0, excess).clear()
            }
        } else {
            pcmTail = combined
        }

        var chunkSumSq = 0.0
        for (v in chunk) chunkSumSq += v.toDouble() * v.toDouble()
        val rms = sqrt(chunkSumSq / chunk.size).toFloat()
        val audioLevel = min(1f, rms * 2.2f)
        val silenceMs = silenceFrames * ((HOP_LENGTH * 1000) / SAMPLE_RATE)

        if (nNew <= 0 || !scoreTemplates) {
            return DetectionResult(0f, "", 0f, "", audioLevel, silenceMs)
        }

        val bufLen = frameRing.size
        val startEndPos = max(0, bufLen - nNew)
        val (introScore, introName) = scoreGroup(introTemplates, startEndPos, bufLen)
        val (outroScore, outroName) = scoreGroup(outroTemplates, startEndPos, bufLen)

        return DetectionResult(
            introScore = introScore,
            introName = introName,
            outroScore = outroScore,
            outroName = outroName,
            audioLevel = audioLevel,
            silenceMs = silenceMs,
        )
    }

    private fun scoreGroup(
        templates: List<JingleTemplate>,
        startEndPos: Int,
        bufLen: Int,
    ): Pair<Float, String> {
        var bestScore = 0f
        var bestName = ""
        val bandMeans = FloatArray(N_BANDS)

        for (tpl in templates) {
            val tLen = tpl.nFrames
            val pat = tpl.pattern
            for (endIdx in startEndPos until bufLen) {
                val endExcl = endIdx + 1
                val startIdx = endExcl - tLen
                if (startIdx < 0) continue

                var engSum = 0f
                for (k in startIdx until endExcl) engSum += energyRing[k]
                if (engSum / tLen < 0.003f) continue

                bandMeans.fill(0f)
                for (k in startIdx until endExcl) {
                    val row = frameRing[k]
                    for (b in 0 until N_BANDS) bandMeans[b] += row[b]
                }
                val invT = 1f / tLen
                for (b in 0 until N_BANDS) bandMeans[b] *= invT

                var dot = 0.0
                var normSq = 0.0
                var pOffset = 0
                for (k in startIdx until endExcl) {
                    val row = frameRing[k]
                    for (b in 0 until N_BANDS) {
                        val c = row[b] - bandMeans[b]
                        normSq += (c * c).toDouble()
                        dot += (c * pat[pOffset + b]).toDouble()
                    }
                    pOffset += N_BANDS
                }
                val norm = sqrt(normSq).toFloat()
                if (norm < 1e-4f) continue
                val score = (dot / norm).toFloat()
                if (score > bestScore) {
                    bestScore = score
                    bestName = tpl.name
                }
            }
        }
        return max(0f, min(1f, bestScore)) to bestName
    }

    private fun computeLogMelFrames(samples: FloatArray): List<FloatArray> {
        if (samples.size < N_FFT) return emptyList()
        val nFrames = 1 + (samples.size - N_FFT) / HOP_LENGTH
        val out = ArrayList<FloatArray>(nFrames)
        for (f in 0 until nFrames) {
            out.add(computeSingleFrame(samples, f * HOP_LENGTH))
        }
        return out
    }

    private fun computeSingleFrame(samples: FloatArray, offset: Int): FloatArray {
        for (i in 0 until N_FFT) {
            fftRe[i] = samples[offset + i] * HANN_WINDOW[i]
            fftIm[i] = 0f
        }
        fftRadix2(fftRe, fftIm)

        val nFreqs = N_FFT / 2 + 1
        val power = FloatArray(nFreqs)
        for (k in 0 until nFreqs) {
            val re = fftRe[k]
            val im = fftIm[k]
            power[k] = re * re + im * im
        }

        val bands = FloatArray(N_BANDS)
        for (b in 0 until N_BANDS) {
            val weights = MEL_FILTERBANK[b]
            var acc = 0f
            for (k in 0 until nFreqs) {
                val w = weights[k]
                if (w != 0f) acc += power[k] * w
            }
            bands[b] = ln1p((acc * 200f).toDouble()).toFloat()
        }
        return bands
    }

    companion object {
        const val SAMPLE_RATE = 8000
        const val N_FFT = 512
        const val HOP_LENGTH = 256
        const val N_BANDS = 32
        private const val F_MIN = 120.0
        private const val F_MAX = 3800.0

        private val HANN_WINDOW = FloatArray(N_FFT) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (N_FFT - 1)))).toFloat()
        }

        private val MEL_FILTERBANK: Array<FloatArray> = buildMelFilterbank()

        private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        private fun buildMelFilterbank(): Array<FloatArray> {
            val nFreqs = N_FFT / 2 + 1
            val fftFreqs = DoubleArray(nFreqs) { k -> (k.toDouble() * SAMPLE_RATE / 2.0) / (nFreqs - 1) }

            val melMin = hzToMel(F_MIN)
            val melMax = hzToMel(F_MAX)
            val hzPoints = DoubleArray(N_BANDS + 2) { i ->
                val frac = i.toDouble() / (N_BANDS + 1)
                melToHz(melMin + frac * (melMax - melMin))
            }

            return Array(N_BANDS) { b ->
                val left = hzPoints[b]
                val center = hzPoints[b + 1]
                val right = hzPoints[b + 2]
                val row = FloatArray(nFreqs)
                var sum = 0.0
                for (k in 0 until nFreqs) {
                    val f = fftFreqs[k]
                    val up = (f - left) / max(center - left, 1e-6)
                    val down = (right - f) / max(right - center, 1e-6)
                    val w = max(0.0, min(up, down))
                    row[k] = w.toFloat()
                    sum += w
                }
                if (sum > 0.0) {
                    for (k in 0 until nFreqs) row[k] = (row[k] / sum).toFloat()
                }
                row
            }
        }

        private fun normalizePatchInPlace(flat: FloatArray, nFrames: Int): Float {
            val means = FloatArray(N_BANDS)
            for (t in 0 until nFrames) {
                val base = t * N_BANDS
                for (b in 0 until N_BANDS) means[b] += flat[base + b]
            }
            val invT = 1f / nFrames
            for (b in 0 until N_BANDS) means[b] *= invT

            var normSq = 0.0
            for (t in 0 until nFrames) {
                val base = t * N_BANDS
                for (b in 0 until N_BANDS) {
                    val c = flat[base + b] - means[b]
                    flat[base + b] = c
                    normSq += (c * c).toDouble()
                }
            }
            val norm = sqrt(normSq).toFloat()
            if (norm < 1e-5f) return 0f
            val invNorm = 1f / norm
            for (i in flat.indices) flat[i] *= invNorm
            return norm
        }

        fun trimSilence(audio: FloatArray, thresholdRatio: Float = 0.015f, padSeconds: Float = 0.08f): FloatArray {
            if (audio.isEmpty()) return audio
            var peak = 0f
            for (v in audio) {
                val a = abs(v)
                if (a > peak) peak = a
            }
            if (peak < 1e-5f) return audio
            val thresh = peak * thresholdRatio
            var first = -1
            var last = -1
            for (i in audio.indices) {
                if (abs(audio[i]) >= thresh) {
                    if (first == -1) first = i
                    last = i
                }
            }
            if (first == -1) return audio
            val pad = (padSeconds * SAMPLE_RATE).toInt()
            val start = max(0, first - pad)
            val end = min(audio.size, last + 1 + pad)
            return audio.copyOfRange(start, end)
        }

        private fun fftRadix2(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wLenRe = cos(ang)
                val wLenIm = sin(ang)
                var i = 0
                while (i < n) {
                    var wRe = 1.0
                    var wIm = 0.0
                    val half = len shr 1
                    for (k in 0 until half) {
                        val uRe = re[i + k].toDouble()
                        val uIm = im[i + k].toDouble()
                        val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                        val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                        re[i + k] = (uRe + vRe).toFloat()
                        im[i + k] = (uIm + vIm).toFloat()
                        re[i + k + half] = (uRe - vRe).toFloat()
                        im[i + k + half] = (uIm - vIm).toFloat()
                        val nextWRe = wRe * wLenRe - wIm * wLenIm
                        wIm = wRe * wLenIm + wIm * wLenRe
                        wRe = nextWRe
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /** Decode a 16-bit PCM WAV stream (any sample rate/channels) to 8 kHz mono float32. */
        fun decodeWavStream(input: InputStream): FloatArray {
            val bytes = input.readBytes()
            if (bytes.size < 44) return FloatArray(0)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            var channels = 1
            var sampleRate = SAMPLE_RATE
            var bitsPerSample = 16
            var dataOffset = 44
            var dataLength = bytes.size - 44

            var pos = 12
            while (pos + 8 <= bytes.size) {
                val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(pos + 4)
                val bodyStart = pos + 8
                if (chunkId == "fmt " && bodyStart + 16 <= bytes.size) {
                    channels = bb.getShort(bodyStart + 2).toInt().coerceAtLeast(1)
                    sampleRate = bb.getInt(bodyStart + 4).coerceAtLeast(1000)
                    bitsPerSample = bb.getShort(bodyStart + 14).toInt().coerceAtLeast(8)
                } else if (chunkId == "data") {
                    dataOffset = bodyStart
                    dataLength = min(chunkSize, bytes.size - bodyStart)
                    break
                }
                pos = bodyStart + chunkSize + (chunkSize and 1)
            }

            if (bitsPerSample != 16 || dataLength <= 0) return FloatArray(0)
            val totalSamples = dataLength / 2
            val frameCount = totalSamples / channels
            val mono = FloatArray(frameCount)
            var idx = dataOffset
            for (f in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    val sample = bb.getShort(idx).toInt() / 32768f
                    sum += sample
                    idx += 2
                }
                mono[f] = sum / channels
            }
            return resampleTo8k(mono, sampleRate)
        }

        fun resampleTo8k(mono: FloatArray, srcRate: Int): FloatArray {
            if (srcRate == SAMPLE_RATE || mono.isEmpty()) return mono
            val ratio = srcRate.toDouble() / SAMPLE_RATE.toDouble()
            val outLen = (mono.size / ratio).toInt().coerceAtLeast(1)
            val out = FloatArray(outLen)
            for (i in 0 until outLen) {
                val srcPos = i * ratio
                val i0 = srcPos.toInt().coerceIn(0, mono.size - 1)
                val i1 = min(i0 + 1, mono.size - 1)
                val frac = (srcPos - i0).toFloat()
                out[i] = mono[i0] + (mono[i1] - mono[i0]) * frac
            }
            return out
        }
    }
}
