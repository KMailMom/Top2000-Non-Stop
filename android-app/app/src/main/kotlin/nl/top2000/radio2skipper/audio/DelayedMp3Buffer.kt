package nl.top2000.radio2skipper.audio

import java.util.ArrayDeque

/**
 * Thread-safe timestamped ring buffer of raw MP3 chunks from the live Icecast stream.
 * Serves both Sonos Wi-Fi and local ExoPlayer delayed by `delaySeconds` behind live analysis.
 */
class DelayedMp3Buffer(private val maxMillis: Long = 25_000L) {

    data class Chunk(val seq: Long, val timestampMs: Long, val data: ByteArray)

    private val lock = Object()
    private val chunks = ArrayDeque<Chunk>()
    private var nextSeq = 0L

    fun push(data: ByteArray) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            nextSeq += 1
            chunks.addLast(Chunk(nextSeq, now, data))
            val cutoff = now - maxMillis
            while (chunks.isNotEmpty() && chunks.first().timestampMs < cutoff) {
                chunks.removeFirst()
            }
            lock.notifyAll()
        }
    }

    fun clear() {
        synchronized(lock) {
            chunks.clear()
            lock.notifyAll()
        }
    }

    fun bufferedSeconds(): Float {
        synchronized(lock) {
            if (chunks.size < 2) return 0f
            return ((chunks.last().timestampMs - chunks.first().timestampMs).coerceAtLeast(0L)) / 1000f
        }
    }

    /**
     * Blocking streaming helper used by LocalStreamServer client threads.
     * Continuously writes delayed raw MP3 bytes to `onBytes` until `isRunning()` returns false
     * or `onBytes` throws (client disconnected).
     */
    fun streamDelayed(
        getDelaySeconds: () -> Float,
        isRunning: () -> Boolean,
        onBytes: (ByteArray) -> Unit,
    ) {
        var cursorSeq: Long? = null

        while (isRunning()) {
            val delayMs = (getDelaySeconds().coerceIn(0f, 15f) * 1000f).toLong()
            val now = System.currentTimeMillis()
            val targetMs = now - delayMs
            val toSend = ArrayList<ByteArray>()
            var waitMs = 120L

            synchronized(lock) {
                if (chunks.isNotEmpty()) {
                    if (cursorSeq == null) {
                        val startTarget = targetMs - 500L
                        var chosen = chunks.first()
                        for (c in chunks) {
                            if (c.timestampMs <= startTarget) chosen = c else break
                        }
                        if (chosen.timestampMs > targetMs + 150L) {
                            waitMs = (chosen.timestampMs - targetMs).coerceIn(30L, 250L)
                        } else {
                            cursorSeq = chosen.seq
                        }
                    }

                    val cur = cursorSeq
                    if (cur != null) {
                        val oldest = chunks.first().seq
                        var seq = if (cur < oldest) oldest else cur
                        for (c in chunks) {
                            if (c.seq < seq) continue
                            if (c.timestampMs <= targetMs) {
                                toSend.add(c.data)
                                seq = c.seq + 1
                            } else {
                                waitMs = (c.timestampMs - targetMs).coerceIn(20L, 200L)
                                break
                            }
                        }
                        cursorSeq = seq
                    }
                }

                if (toSend.isEmpty()) {
                    try {
                        lock.wait(waitMs)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }

            for (bytes in toSend) {
                onBytes(bytes)
            }
        }
    }
}
