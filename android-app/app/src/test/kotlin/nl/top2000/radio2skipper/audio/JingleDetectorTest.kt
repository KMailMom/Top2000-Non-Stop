package nl.top2000.radio2skipper.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class JingleDetectorTest {

    @Test
    fun detectsRealIntroAndOutroWavFiles() {
        val introFile = File("src/main/assets/jingles/intro/intro.wav")
        val outroFile = File("src/main/assets/jingles/outro/outro.wav")
        assertTrue("intro.wav must exist at ${introFile.absolutePath}", introFile.exists())
        assertTrue("outro.wav must exist at ${outroFile.absolutePath}", outroFile.exists())

        val introPcm = introFile.inputStream().use { JingleDetector.decodeWavStream(it) }
        val outroPcm = outroFile.inputStream().use { JingleDetector.decodeWavStream(it) }

        val detector = JingleDetector()
        assertTrue(detector.addTemplateFromPcm("intro", "intro.wav", introPcm))
        assertTrue(detector.addTemplateFromPcm("outro", "outro.wav", outroPcm))

        val rng = Random(42)
        val pad = FloatArray(JingleDetector.SAMPLE_RATE * 3) { ((rng.nextFloat() - 0.5f) * 0.08f) }
        val scaledIntro = FloatArray(introPcm.size) { i ->
            introPcm[i] * 0.45f + (rng.nextFloat() - 0.5f) * 0.015f
        }
        val scaledOutro = FloatArray(outroPcm.size) { i ->
            outroPcm[i] * 0.85f + (rng.nextFloat() - 0.5f) * 0.015f
        }

        val stream = FloatArray(pad.size * 3 + scaledIntro.size + scaledOutro.size)
        var cursor = 0
        System.arraycopy(pad, 0, stream, cursor, pad.size); cursor += pad.size
        System.arraycopy(scaledIntro, 0, stream, cursor, scaledIntro.size); cursor += scaledIntro.size
        val introBoundary = cursor + JingleDetector.SAMPLE_RATE
        System.arraycopy(pad, 0, stream, cursor, pad.size); cursor += pad.size
        System.arraycopy(scaledOutro, 0, stream, cursor, scaledOutro.size); cursor += scaledOutro.size
        System.arraycopy(pad, 0, stream, cursor, pad.size)

        var maxIntroInIntro = 0f
        var maxOutroInIntro = 0f
        var maxIntroInOutro = 0f
        var maxOutroInOutro = 0f

        val chunkSize = JingleDetector.SAMPLE_RATE / 5
        var pos = 0
        while (pos < stream.size) {
            val end = minOf(pos + chunkSize, stream.size)
            val res = detector.processPcm(stream.copyOfRange(pos, end))
            if (end <= introBoundary) {
                if (res.introScore > maxIntroInIntro) maxIntroInIntro = res.introScore
                if (res.outroScore > maxOutroInIntro) maxOutroInIntro = res.outroScore
            } else {
                if (res.introScore > maxIntroInOutro) maxIntroInOutro = res.introScore
                if (res.outroScore > maxOutroInOutro) maxOutroInOutro = res.outroScore
            }
            pos = end
        }

        println("Kotlin JingleDetector -> INTRO: intro=$maxIntroInIntro outro=$maxOutroInIntro | OUTRO: intro=$maxIntroInOutro outro=$maxOutroInOutro")
        assertTrue("Expected intro > 0.85, got $maxIntroInIntro", maxIntroInIntro > 0.85f)
        assertTrue("Expected outro > 0.85, got $maxOutroInOutro", maxOutroInOutro > 0.85f)
        assertTrue("Expected low outro in intro, got $maxOutroInIntro", maxOutroInIntro < 0.45f)
        assertTrue("Expected low intro in outro, got $maxIntroInOutro", maxIntroInOutro < 0.45f)
    }
}
