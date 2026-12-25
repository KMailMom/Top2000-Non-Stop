package nl.top2000.radio2skipper.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class WaveformJingleDetectorTest {

    private val rate = JingleDetector.SAMPLE_RATE

    private fun jingle(kind: String): FloatArray =
        File("src/main/assets/jingles/$kind/$kind.wav").inputStream().use { JingleDetector.decodeWavStream(it) }

    private fun detector() = WaveformJingleDetector().apply {
        assertEquals("intro gives a lead and an intro window", 2, addTemplate("intro", "intro.wav", jingle("intro")))
        assertEquals(1, addTemplate("outro", "outro.wav", jingle("outro")))
    }

    /** Noise with the given pieces mixed in, fed in MP3-frame sized chunks like the live decoder does. */
    private fun hits(seconds: Int, noise: Float, vararg parts: Pair<Int, FloatArray>): List<WaveHit> {
        val rng = Random(7)
        val stream = FloatArray(seconds * rate) { (rng.nextFloat() - 0.5f) * noise }
        for ((startSec, pcm) in parts) for (i in pcm.indices) stream[startSec * rate + i] += pcm[i] * 0.5f
        val det = detector()
        val out = ArrayList<WaveHit>()
        var pos = 0
        while (pos < stream.size) {
            val end = minOf(pos + 209, stream.size)
            out += det.processPcm(stream.copyOfRange(pos, end)).hits
            pos = end
        }
        return out
    }

    @Test
    fun findsLeadIntroAndOutroExactlyOnceInOrder() {
        val found = hits(30, 0.05f, 4 to jingle("intro"), 18 to jingle("outro"))
        assertEquals(listOf(WaveHitKind.LEAD, WaveHitKind.INTRO, WaveHitKind.OUTRO), found.map { it.kind })
        assertTrue("scores: $found", found.all { it.score > 0.7f })
    }

    @Test
    fun noiseGivesNoHits() {
        assertTrue(hits(30, 0.6f).isEmpty())
    }

    @Test
    fun silenceGivesNoHits() {
        assertTrue(hits(10, 0f).isEmpty())
    }
}
