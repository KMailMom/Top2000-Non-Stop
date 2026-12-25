package nl.top2000.radio2skipper.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DelayedMp3BufferTest {

    private var now = 100_000L
    private val buffer = DelayedMp3Buffer(clock = { now })

    /** Every chunk is 100 ms of audio at 192 kbps; its first byte tells which one it is. */
    private fun chunk(index: Int) = ByteArray(2_400).also { it[0] = index.toByte() }

    private fun burst(indices: IntRange, totalMs: Long) {
        val start = now
        indices.forEachIndexed { i, index ->
            now = start + totalMs * (i + 1) / indices.count()
            buffer.push(chunk(index))
        }
    }

    private fun live(indices: IntRange) = indices.forEach {
        now += 100L
        buffer.push(chunk(it))
    }

    private fun indices(ready: DelayedMp3Buffer.Ready) = ready.chunks.map { it[0].toInt() }

    @Test
    fun burstCountsAsHistorySoPlaybackStartsAtOnce() {
        buffer.beginSegment(192)
        burst(1..90, totalMs = 700L)
        val cursor = DelayedMp3Buffer.Cursor()
        assertFalse(buffer.isReady())
        assertTrue(buffer.takeReady(cursor, 4_000L, 2_800L).chunks.isEmpty())

        now += 260L
        assertTrue(buffer.isReady())
        assertEquals(8.9f, buffer.bufferedSeconds(), 0.05f)
        val first = indices(buffer.takeReady(cursor, 4_000L, 2_800L))
        // Newest chunk is 90; the listener starts 6.8 s behind now and gets everything up to 4 s behind now
        assertEquals(24, first.first())
        assertEquals(52, first.last())
    }

    @Test
    fun listenerStaysTheConfiguredDelayBehindLive() {
        buffer.beginSegment(192)
        burst(1..90, totalMs = 700L)
        now += 260L
        val cursor = DelayedMp3Buffer.Cursor()
        buffer.takeReady(cursor, 4_000L, 2_800L)
        now -= 260L
        live(91..110)
        assertEquals((53..70).toList(), indices(buffer.takeReady(cursor, 4_000L, 2_800L)))
    }

    @Test
    fun withoutBurstItWaitsForTheFullDelay() {
        buffer.beginSegment(192)
        live(1..35)
        val cursor = DelayedMp3Buffer.Cursor()
        assertTrue(buffer.takeReady(cursor, 4_000L, 2_800L).chunks.isEmpty())
        live(36..45)
        assertEquals(1, indices(buffer.takeReady(cursor, 4_000L, 2_800L)).first())
    }

    @Test
    fun reconnectBurstDoesNotRepeatOrSkipAudio() {
        buffer.beginSegment(192)
        burst(1..90, totalMs = 700L)
        now += 260L
        val cursor = DelayedMp3Buffer.Cursor()
        buffer.takeReady(cursor, 4_000L, 2_800L)

        // Connection lost for ~2 s: chunks 91..112 are missed live and come back in the next burst
        now += 1_300L
        buffer.beginSegment(192)
        burst(30..112, totalMs = 640L)
        now += 260L
        val afterwards = mutableListOf<Int>()
        repeat(70) {
            afterwards += indices(buffer.takeReady(cursor, 4_000L, 2_800L))
            now += 100L
        }
        assertEquals(afterwards.sorted().distinct(), afterwards)
        assertEquals(53, afterwards.first())
        assertEquals(112, afterwards.last())
        // Clock alignment between two connections is only accurate to about one chunk
        assertTrue("$afterwards", afterwards.zipWithNext().all { (a, b) -> b - a <= 3 })
    }

    @Test
    fun clearForgetsThePreviousSession() {
        buffer.beginSegment(192)
        burst(1..90, totalMs = 700L)
        buffer.clear()
        now += 5_000L
        assertFalse(buffer.isReady())
        assertEquals(0f, buffer.bufferedSeconds(), 0f)
    }
}
