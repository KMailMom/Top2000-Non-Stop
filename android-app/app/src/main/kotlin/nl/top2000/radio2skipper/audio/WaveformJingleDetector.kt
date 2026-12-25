package nl.top2000.radio2skipper.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class WaveHitKind { LEAD, INTRO, OUTRO }

data class WaveHit(val kind: WaveHitKind, val score: Float, val name: String)

/** Live scores for the meter plus [hits]: only confirmed detections may cause a switch. */
data class WaveResult(
    val lead: Float = 0f,
    val intro: Float = 0f,
    val outro: Float = 0f,
    val hits: List<WaveHit> = emptyList(),
)

/**
 * Compares the raw Radio 2 waveform with the jingle recordings (normalized cross-correlation).
 * The STER jingles are the exact same recording every time, which gives a far sharper peak than
 * the spectral pattern in [JingleDetector]. 1-to-1 port of app/wave_detector.py: keep both equal.
 */
class WaveformJingleDetector {

    private class Window(val kind: WaveHitKind, val name: String, val re: DoubleArray, val im: DoubleArray, val norm: Double)

    private val windows = ArrayList<Window>()
    private val fft = Fft(N_FFT)

    private val incoming = FloatArray(HOP)
    private var incomingCount = 0
    private val history = FloatArray(WINDOW + HOP) // 1 extra sample for the pre-emphasis
    private var filled = 0
    private var pending: WaveHit? = null
    private var jingleWait = 0
    private var leadWait = 0
    private var last = WaveResult()

    private val y = DoubleArray(WINDOW + HOP - 1)
    private val energy = DoubleArray(HOP)
    private val specRe = DoubleArray(N_FFT)
    private val specIm = DoubleArray(N_FFT)
    private val corrRe = DoubleArray(N_FFT)
    private val corrIm = DoubleArray(N_FFT)

    @Synchronized
    fun clearTemplates() {
        windows.clear()
        resetStreamState()
    }

    /** Adds a jingle (8 kHz mono). Returns the number of search windows taken from it. */
    @Synchronized
    fun addTemplate(kind: String, name: String, pcm8kMono: FloatArray): Int {
        val pcm = JingleDetector.trimSilence(pcm8kMono)
        var added = 0
        for ((winKind, start) in templateWindows(kind, pcm.size)) {
            val re = DoubleArray(N_FFT)
            val im = DoubleArray(N_FFT)
            var mean = 0.0
            for (i in 0 until WINDOW) {
                val prev = if (i == 0) 0f else pcm[start + i - 1]
                re[i] = pcm[start + i].toDouble() - PRE_EMPHASIS * prev
                mean += re[i]
            }
            mean /= WINDOW
            var sumSq = 0.0
            for (i in 0 until WINDOW) {
                re[i] -= mean
                sumSq += re[i] * re[i]
            }
            val norm = sqrt(sumSq)
            if (norm < 1e-4) continue
            fft.transform(re, im)
            windows.add(Window(winKind, name, re, im, norm))
            added += 1
        }
        return added
    }

    @Synchronized
    fun resetStreamState() {
        incomingCount = 0
        history.fill(0f)
        filled = 0
        pending = null
        jingleWait = 0
        leadWait = 0
        last = WaveResult()
    }

    /** Accepts chunks of any size; the analysis itself runs once per 0.2 s of audio. */
    @Synchronized
    fun processPcm(chunk: FloatArray): WaveResult {
        val hits = ArrayList<WaveHit>()
        var peak: WaveResult? = null
        var pos = 0
        while (pos < chunk.size) {
            val n = min(HOP - incomingCount, chunk.size - pos)
            System.arraycopy(chunk, pos, incoming, incomingCount, n)
            incomingCount += n
            pos += n
            if (incomingCount == HOP) {
                incomingCount = 0
                val r = processHop(hits)
                val p = peak
                peak = if (p == null) r else WaveResult(max(p.lead, r.lead), max(p.intro, r.intro), max(p.outro, r.outro))
            }
        }
        peak?.let { last = it }
        return if (hits.isEmpty()) last else last.copy(hits = hits)
    }

    private fun processHop(hits: MutableList<WaveHit>): WaveResult {
        System.arraycopy(history, HOP, history, 0, WINDOW)
        System.arraycopy(incoming, 0, history, WINDOW, HOP)
        filled = min(filled + HOP, WINDOW + HOP)

        val scores = DoubleArray(3)
        val names = arrayOf("", "", "")
        if (windows.isNotEmpty() && filled >= WINDOW + HOP) correlate(scores, names)

        val lead = scores[WaveHitKind.LEAD.ordinal].toFloat()
        val intro = scores[WaveHitKind.INTRO.ordinal].toFloat()
        val outro = scores[WaveHitKind.OUTRO.ordinal].toFloat()

        if (leadWait > 0) {
            leadWait -= 1
        } else if (lead >= LEAD_THRESHOLD) {
            hits.add(WaveHit(WaveHitKind.LEAD, lead, names[WaveHitKind.LEAD.ordinal]))
            leadWait = REFRACTORY_HOPS
        }

        // Intro and outro share part of their melody and peak together: wait until the peak has
        // passed (0.2 s) and let the higher of the two win.
        val kind = if (intro > outro) WaveHitKind.INTRO else WaveHitKind.OUTRO
        val top = max(intro, outro)
        val waiting = pending
        if (jingleWait > 0) {
            jingleWait -= 1
        } else if (waiting != null && top <= waiting.score) {
            hits.add(waiting)
            pending = null
            jingleWait = REFRACTORY_HOPS
        } else if (top >= JINGLE_THRESHOLD) {
            pending = WaveHit(kind, top, names[kind.ordinal])
        }
        return WaveResult(lead, intro, outro)
    }

    private fun correlate(scores: DoubleArray, names: Array<String>) {
        for (i in y.indices) y[i] = history[i + 1].toDouble() - PRE_EMPHASIS * history[i]

        var e = 0.0
        for (i in 0 until WINDOW) e += y[i] * y[i]
        var anyLoud = false
        for (p in 0 until HOP) {
            energy[p] = e
            if (e > MIN_ENERGY) anyLoud = true
            if (p + WINDOW < y.size) e += y[p + WINDOW] * y[p + WINDOW] - y[p] * y[p]
        }
        if (!anyLoud) return

        specRe.fill(0.0)
        specIm.fill(0.0)
        System.arraycopy(y, 0, specRe, 0, y.size)
        fft.transform(specRe, specIm)

        // Two real correlations fit in one complex inverse FFT (real part = a, imaginary part = b).
        var w = 0
        while (w < windows.size) {
            val a = windows[w]
            val b = windows.getOrNull(w + 1)
            for (k in 0 until N_FFT) {
                val aRe = specRe[k] * a.re[k] + specIm[k] * a.im[k]
                val aIm = specIm[k] * a.re[k] - specRe[k] * a.im[k]
                if (b == null) {
                    corrRe[k] = aRe
                    corrIm[k] = -aIm
                } else {
                    val bRe = specRe[k] * b.re[k] + specIm[k] * b.im[k]
                    val bIm = specIm[k] * b.re[k] - specRe[k] * b.im[k]
                    corrRe[k] = aRe - bIm
                    corrIm[k] = -(aIm + bRe)
                }
            }
            fft.transform(corrRe, corrIm) // inverse via conjugation; the scale follows below
            var bestA = 0.0
            var bestB = 0.0
            for (p in 0 until HOP) {
                if (energy[p] <= MIN_ENERGY) continue
                val scale = 1.0 / (N_FFT * sqrt(energy[p]))
                bestA = max(bestA, corrRe[p] * scale / a.norm)
                if (b != null) bestB = max(bestB, -corrIm[p] * scale / b.norm)
            }
            keepBest(a, bestA, scores, names)
            if (b != null) keepBest(b, bestB, scores, names)
            w += 2
        }
    }

    private fun keepBest(win: Window, score: Double, scores: DoubleArray, names: Array<String>) {
        if (score > scores[win.kind.ordinal]) {
            scores[win.kind.ordinal] = min(1.0, score)
            names[win.kind.ordinal] = win.name
        }
    }

    /**
     * In-place radix-2 FFT. Twiddles are stored per stage (stage with half size h starts at index h),
     * so every butterfly loop walks through memory sequentially.
     */
    private class Fft(private val n: Int) {
        private val cosT = DoubleArray(n)
        private val sinT = DoubleArray(n)
        private val rev = IntArray(n).also { r ->
            val bits = Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
        }

        init {
            var half = 1
            while (half < n) {
                for (k in 0 until half) {
                    cosT[half + k] = cos(PI * k / half)
                    sinT[half + k] = -sin(PI * k / half)
                }
                half = half shl 1
            }
        }

        fun transform(re: DoubleArray, im: DoubleArray) {
            for (i in 0 until n) {
                val j = rev[i]
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var half = 1
            while (half < n) {
                var i = 0
                while (i < n) {
                    for (k in 0 until half) {
                        val a = i + k
                        val b = a + half
                        val c = cosT[half + k]
                        val s = sinT[half + k]
                        val xr = re[b] * c - im[b] * s
                        val xi = re[b] * s + im[b] * c
                        re[b] = re[a] - xr
                        im[b] = im[a] - xi
                        re[a] += xr
                        im[a] += xi
                    }
                    i += half shl 1
                }
                half = half shl 1
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = JingleDetector.SAMPLE_RATE
        private const val WINDOW = 2 * SAMPLE_RATE // every search window is 2 seconds
        private const val HOP = 1600 // analyse every 0.2 seconds
        private const val N_FFT = 32768
        private const val PRE_EMPHASIS = 0.95
        private const val MIN_ENERGY = 1e-6

        // Fixed on ~15 hours of broadcasts, then checked on 17 other hours (24-12-2026).
        const val JINGLE_THRESHOLD = 0.35f
        const val LEAD_THRESHOLD = 0.40f
        private const val REFRACTORY_HOPS = 8

        /** Which 2-second parts of a jingle recording to search for (kind to start sample). */
        fun templateWindows(kind: String, nSamples: Int): List<Pair<WaveHitKind, Int>> {
            val dur = nSamples.toFloat() / SAMPLE_RATE
            if (nSamples < WINDOW) return emptyList()
            return when {
                // 0-2 s: the sound that only precedes block 1. 4-6 s: the intro melody itself.
                kind == "intro" && dur in 7.0f..7.8f ->
                    listOf(WaveHitKind.LEAD to 0, WaveHitKind.INTRO to 4 * SAMPLE_RATE)
                kind == "outro" && dur in 3.6f..4.3f -> listOf(WaveHitKind.OUTRO to SAMPLE_RATE)
                else -> listOf((if (kind == "intro") WaveHitKind.INTRO else WaveHitKind.OUTRO) to (nSamples - WINDOW) / 2)
            }
        }
    }
}
