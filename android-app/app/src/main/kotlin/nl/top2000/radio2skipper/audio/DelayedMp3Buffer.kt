package nl.top2000.radio2skipper.audio

import java.util.ArrayDeque

/**
 * Thread-safe ring buffer of raw MP3 chunks from the live Icecast stream.
 * Serves both Sonos Wi-Fi and local ExoPlayer delayed by `delaySeconds` behind live analysis.
 *
 * On connect, Icecast first sends a burst of audio from the past. Chunks are therefore dated by their
 * position in the stream, not by arrival: a burst of ten seconds counts as ten seconds of history, so
 * playback can start at once instead of waiting for the delay to pass in real time.
 */
class DelayedMp3Buffer(
    private val maxMillis: Long = 25_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    /** One HTTP connection. [anchorMs] is the clock time that corresponds to stream position zero. */
    private class Segment(val bytesPerMs: Double, val startedAtMs: Long) {
        var bytes = 0L
        var anchorMs = Double.MAX_VALUE
        var settleRefMs = Double.MAX_VALUE
        var lastShiftAtMs = startedAtMs
    }

    private class Chunk(
        val seq: Long,
        val segment: Segment,
        val positionMs: Double,
        val arrivalMs: Long,
        val data: ByteArray,
    ) {
        val liveAtMs: Double get() = segment.anchorMs + positionMs
    }

    /** Read position of one listener. */
    class Cursor {
        internal var nextSeq = -1L
        internal var segment: Any? = null
        internal var lastSentMs = Double.NEGATIVE_INFINITY
    }

    class Ready(val chunks: List<ByteArray>, val waitMs: Long)

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // wait/notify
    private val lock = Object()
    private val chunks = ArrayDeque<Chunk>()
    private var current: Segment? = null
    private var nextSeq = 0L

    /** Call after every (re)connect, before the first [push]. The stream has a constant bitrate. */
    fun beginSegment(bitrateKbps: Int) {
        synchronized(lock) { current = Segment(bitrateKbps / 8.0, clock()) }
    }

    fun push(data: ByteArray) {
        synchronized(lock) {
            val now = clock()
            val seg = current ?: Segment(DEFAULT_BITRATE_KBPS / 8.0, now).also { current = it }
            seg.bytes += data.size
            nextSeq += 1
            chunks.addLast(Chunk(nextSeq, seg, seg.bytes / seg.bytesPerMs, now, data))

            // The chunk with the least network delay marks the live edge. Only recent chunks count, so
            // clock drift between the radio station and this phone cannot build up over the day.
            seg.anchorMs = chunks.filter { it.segment === seg }.minOf { it.arrivalMs - it.positionMs }
            if (seg.anchorMs < seg.settleRefMs - SETTLE_TOLERANCE_MS) {
                seg.settleRefMs = seg.anchorMs
                seg.lastShiftAtMs = now
            }

            while (chunks.size > 1 && chunks.first().arrivalMs < now - maxMillis) chunks.removeFirst()
            while (chunks.size > 1 && chunks.first().liveAtMs < now - maxMillis) chunks.removeFirst()
            lock.notifyAll()
        }
    }

    fun clear() {
        synchronized(lock) {
            chunks.clear()
            current = null
            lock.notifyAll()
        }
    }

    fun bufferedSeconds(): Float {
        synchronized(lock) {
            if (chunks.size < 2) return 0f
            return ((chunks.last().liveAtMs - chunks.first().liveAtMs).coerceAtLeast(0.0) / 1000.0).toFloat()
        }
    }

    /** True once the connect burst is in, so the live edge is known and a player can start. */
    fun isReady(): Boolean = synchronized(lock) {
        chunks.isNotEmpty() && chunks.last().segment === current && isSettled(chunks.last().segment, clock())
    }

    private fun isSettled(seg: Segment, now: Long): Boolean =
        seg !== current || now - seg.lastShiftAtMs >= SETTLE_MS || now - seg.startedAtMs >= MAX_SETTLE_MS

    /**
     * Returns everything [cursor] may hear now. A new listener starts [prerollMs] earlier than the delay
     * requires, which fills its player buffer immediately.
     */
    fun takeReady(cursor: Cursor, delayMs: Long, prerollMs: Long): Ready = synchronized(lock) {
        val none = emptyList<ByteArray>()
        if (chunks.isEmpty()) return Ready(none, IDLE_WAIT_MS)
        val now = clock()
        val targetMs = now - delayMs

        if (cursor.nextSeq < 0) {
            val seg = chunks.last().segment
            if (!isSettled(seg, now)) return Ready(none, SETTLE_POLL_MS)
            val own = chunks.filter { it.segment === seg }
            val start = own.lastOrNull { it.liveAtMs <= targetMs - prerollMs } ?: own.first()
            if (start.liveAtMs > targetMs + 150) {
                return Ready(none, (start.liveAtMs - targetMs).toLong().coerceIn(30L, 250L))
            }
            cursor.nextSeq = start.seq
        }

        val out = ArrayList<ByteArray>()
        var waitMs = IDLE_WAIT_MS
        for (c in chunks) {
            if (c.seq < cursor.nextSeq) continue
            val newConnection = cursor.segment != null && cursor.segment !== c.segment
            if (newConnection) {
                if (!isSettled(c.segment, now)) {
                    waitMs = SETTLE_POLL_MS
                    break
                }
                // The burst after a reconnect overlaps what was already played
                if (c.liveAtMs <= cursor.lastSentMs) {
                    cursor.nextSeq = c.seq + 1
                    continue
                }
            }
            if (c.liveAtMs > targetMs) {
                waitMs = (c.liveAtMs - targetMs).toLong().coerceIn(20L, 200L)
                break
            }
            out.add(c.data)
            cursor.segment = c.segment
            cursor.lastSentMs = c.liveAtMs
            cursor.nextSeq = c.seq + 1
        }
        Ready(out, waitMs)
    }

    /**
     * Blocking streaming helper used by LocalStreamServer client threads.
     * Continuously writes delayed raw MP3 bytes to `onBytes` until `isRunning()` returns false
     * or `onBytes` throws (client disconnected).
     */
    fun streamDelayed(
        getDelaySeconds: () -> Float,
        prerollMs: Long,
        isRunning: () -> Boolean,
        onBytes: (ByteArray) -> Unit,
    ) {
        val cursor = Cursor()
        while (isRunning()) {
            val delayMs = (getDelaySeconds().coerceIn(0f, 15f) * 1000f).toLong()
            val ready = takeReady(cursor, delayMs, prerollMs)
            if (ready.chunks.isEmpty()) {
                try {
                    synchronized(lock) { lock.wait(ready.waitMs) }
                } catch (_: InterruptedException) {
                    return
                }
            }
            ready.chunks.forEach(onBytes)
        }
    }

    companion object {
        const val DEFAULT_BITRATE_KBPS = 192

        private const val IDLE_WAIT_MS = 120L
        private const val SETTLE_POLL_MS = 40L
        private const val SETTLE_TOLERANCE_MS = 100.0
        private const val SETTLE_MS = 250L
        private const val MAX_SETTLE_MS = 3_000L
    }
}
