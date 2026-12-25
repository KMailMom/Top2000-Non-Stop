package nl.top2000.radio2skipper.audio

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded HTTP server on port 8088 that serves the delayed NPO Radio 2 MP3 stream
 * to Sonos speakers over LAN (x-rincon-mp3radio://<phone-ip>:8088/radio.mp3) and to local ExoPlayer.
 */
class LocalStreamServer(
    private val buffer: DelayedMp3Buffer,
    private val getDelaySeconds: () -> Float,
    /** Extra audio a new listener gets at once; the argument tells whether it is this phone itself. */
    private val getPrerollMs: (isLocalPlayer: Boolean) -> Long,
    val port: Int = DEFAULT_PORT,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val clientPool = Executors.newCachedThreadPool()
    private val activeClients = ConcurrentHashMap.newKeySet<Socket>()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val ss = ServerSocket(port)
            ss.reuseAddress = true
            serverSocket = ss
            acceptThread = Thread({
                while (running.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        clientPool.execute { handleClient(client) }
                    } catch (e: Exception) {
                        if (running.get()) Log.w(TAG, "Accept error: ${e.message}")
                    }
                }
            }, "Radio2-LocalHttpServer").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            running.set(false)
            Log.e(TAG, "Failed to start local HTTP server on port $port", e)
        }
    }

    fun stop() {
        running.set(false)
        disconnectActiveClients()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
    }

    /** Immediately close all active HTTP radio stream connections (e.g. when switching away from Radio 2). */
    fun disconnectActiveClients() {
        val snapshot = activeClients.toList()
        activeClients.clear()
        snapshot.forEach { sock -> runCatching { sock.close() } }
    }

    private fun handleClient(socket: Socket) {
        activeClients.add(socket)
        socket.use { s ->
            try {
                s.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return
                // Drain request headers
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0)?.uppercase() ?: "GET"
                val path = parts.getOrNull(1) ?: "/"

                val out = s.getOutputStream()
                if (!path.startsWith("/radio.mp3")) {
                    val body = "Radio 2 Reclame-Vervanger Stream Server\r\n"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    out.write(resp.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: audio/mpeg\r\n")
                    append("Cache-Control: no-store, no-cache\r\n")
                    append("Pragma: no-cache\r\n")
                    append("icy-name: NPO Radio 2 (Live)\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                out.flush()

                if (method == "HEAD") return

                s.soTimeout = 0
                buffer.streamDelayed(
                    getDelaySeconds = getDelaySeconds,
                    prerollMs = getPrerollMs(s.inetAddress.isLoopbackAddress),
                    isRunning = { running.get() && !s.isClosed },
                    onBytes = { chunk ->
                        out.write(chunk)
                        out.flush()
                    },
                )
            } catch (_: Exception) {
                // Client disconnected cleanly
            } finally {
                activeClients.remove(s)
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 8088
        private const val TAG = "LocalStreamServer"
    }
}
