package nl.top2000.radio2skipper.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import nl.top2000.radio2skipper.model.ChromecastDeviceInfo
import nl.top2000.radio2skipper.net.WifiNetworkBinder
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.roundToInt

/**
 * Pure Kotlin native Google Cast (CASTV2) controller for Chromecast, Google Nest speakers,
 * Nest Hub and Google TV devices on the local Wi-Fi network.
 *
 * - Discovers devices via Android's built-in NsdManager (_googlecast._tcp.)
 * - Streams delayed NPO Radio 2 MP3 audio via Default Media Receiver (CC1AD845)
 * - Controls Chromecast volume with smooth fades
 * - Attempts Spotify Cast App (CC32E753) wake-up handshake before Spotify Connect transfer
 */
class ChromecastController(private val context: Context) {

    private val reqCounter = AtomicInteger(1)
    @Volatile private var lastActiveSessionId: String = ""

    private val sslContext: SSLContext by lazy {
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
    }

    @Suppress("DEPRECATION")
    fun discoverDevices(timeoutMs: Long = 3500L): List<ChromecastDeviceInfo> {
        val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return emptyList()
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("Radio2ChromecastMdns")?.apply {
            setReferenceCounted(true)
            runCatching { acquire() }
        }

        val found = ConcurrentHashMap<String, ChromecastDeviceInfo>()
        val pendingResolve = LinkedBlockingQueue<NsdServiceInfo>()
        val seenServices = ConcurrentHashMap.newKeySet<String>()

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(service: NsdServiceInfo?) {
                if (service == null) return
                val key = service.serviceName ?: return
                if (seenServices.add(key)) {
                    pendingResolve.offer(service)
                }
            }
            override fun onServiceLost(service: NsdServiceInfo?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "NSD startDiscoveryFailed: $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }

        try {
            nsdManager.discoverServices("_googlecast._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(100L)
                val svc = pendingResolve.poll(remaining.coerceAtMost(400L), TimeUnit.MILLISECONDS) ?: continue
                val latch = CountDownLatch(1)
                runCatching {
                    nsdManager.resolveService(
                        svc,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                                latch.countDown()
                            }
                            override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                try {
                                    if (resolved != null) {
                                        val host = resolved.host?.hostAddress?.trim().orEmpty()
                                        val port = resolved.port
                                        if (host.isNotBlank() && port > 0) {
                                            val attrs = resolved.attributes
                                            val fn = attrs["fn"]?.toString(Charsets.UTF_8)?.trim()
                                                ?.takeIf { it.isNotBlank() }
                                                ?: resolved.serviceName.orEmpty()
                                            val md = attrs["md"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
                                            val id = attrs["id"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
                                            val key = "$host:$port"
                                            found[key] = ChromecastDeviceInfo(
                                                name = fn,
                                                model = md.ifBlank { "Chromecast" },
                                                ip = host,
                                                port = port,
                                                uuid = id,
                                            )
                                        }
                                    }
                                } finally {
                                    latch.countDown()
                                }
                            }
                        }
                    )
                }.onFailure { latch.countDown() }
                latch.await(900L, TimeUnit.MILLISECONDS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Chromecast discovery fout: ${e.message}")
        } finally {
            runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }

        return found.values.sortedBy { it.name.lowercase() }
    }

    /** Probe a manually entered Chromecast IP (default port 8009) when router blocks mDNS. */
    fun probeManualIp(ip: String, port: Int = 8009): ChromecastDeviceInfo? {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return null
        val friendlyName = runCatching {
            val conn = WifiNetworkBinder.openWifiHttpConnection(context, URL("http://$cleanIp:8008/setup/eureka_info?options=detail")).apply {
                connectTimeout = 2500
                readTimeout = 2500
            }
            try {
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    JSONObject(body).optString("name", "").trim()
                } else ""
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")

        // Verify CASTV2 socket is reachable
        val reachable = runCatching {
            withCastSocket(cleanIp, port) { sock, input, output ->
                sendConnect(output, RECEIVER_ID)
                val status = sendAndWaitForType(input, output, RECEIVER_ID, NS_RECEIVER, JSONObject().put("type", "GET_STATUS"), "RECEIVER_STATUS", 3000L)
                status != null
            }
        }.getOrDefault(false)

        if (!reachable) return null
        return ChromecastDeviceInfo(
            name = friendlyName.ifBlank { "Chromecast ($cleanIp)" },
            model = "Chromecast",
            ip = cleanIp,
            port = port,
            uuid = cleanIp,
        )
    }

    fun getVolume(host: String, port: Int = 8009): Int {
        return withCastSocket(host, port) { _, input, output ->
            sendConnect(output, RECEIVER_ID)
            val status = sendAndWaitForType(
                input, output, RECEIVER_ID, NS_RECEIVER,
                JSONObject().put("type", "GET_STATUS"),
                "RECEIVER_STATUS",
                3500L,
            )
            val level = status?.optJSONObject("status")?.optJSONObject("volume")?.optDouble("level", 0.5) ?: 0.5
            (level * 100.0).roundToInt().coerceIn(0, 100)
        }
    }

    fun setVolume(host: String, port: Int = 8009, volumePercent: Int): Int {
        val clamped = volumePercent.coerceIn(0, 100)
        val level = clamped / 100.0
        withCastSocket(host, port) { _, input, output ->
            sendConnect(output, RECEIVER_ID)
            val payload = JSONObject()
                .put("type", "SET_VOLUME")
                .put("volume", JSONObject().put("level", level).put("muted", false))
            sendAndWaitForType(input, output, RECEIVER_ID, NS_RECEIVER, payload, "RECEIVER_STATUS", 2500L)
        }
        return clamped
    }

    fun playRadio(
        device: ChromecastDeviceInfo,
        localPort: Int,
        useDelayedStream: Boolean,
        directStreamUrl: String,
    ): String {
        val (streamUrl, label) = if (useDelayedStream) {
            val lanIp = getLocalIpForTarget(device.ip)
            "http://$lanIp:$localPort/radio.mp3?t=${System.currentTimeMillis()}" to "Vertraagde stream (${device.name})"
        } else {
            directStreamUrl to "Directe NPO Radio 2 stream (${device.name})"
        }

        withCastSocket(device.ip, device.port) { _, input, output ->
            sendConnect(output, RECEIVER_ID)
            val launchPayload = JSONObject()
                .put("type", "LAUNCH")
                .put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
            val status = sendAndWaitForType(
                input, output, RECEIVER_ID, NS_RECEIVER, launchPayload, "RECEIVER_STATUS", 8000L,
                predicate = { json -> findApp(json, DEFAULT_MEDIA_RECEIVER_APP_ID) != null },
            ) ?: throw RuntimeException("Chromecast opende de media-ontvanger niet op tijd")

            val appObj = findApp(status, DEFAULT_MEDIA_RECEIVER_APP_ID)
                ?: throw RuntimeException("Kon Chromecast sessie voor media-ontvanger niet vinden")
            val transportId = appObj.optString("transportId", "")
            val sessionId = appObj.optString("sessionId", "")
            if (transportId.isBlank()) throw RuntimeException("Chromecast transportId ontbreekt")
            lastActiveSessionId = sessionId

            sendConnect(output, transportId)

            val metadata = JSONObject()
                .put("metadataType", 3) // MUSIC_TRACK
                .put("title", "NPO Radio 2 Live")
                .put("artist", "Top 2000 Non-Stop")
            val media = JSONObject()
                .put("contentId", streamUrl)
                .put("streamType", "LIVE")
                .put("contentType", "audio/mpeg")
                .put("metadata", metadata)
            val loadPayload = JSONObject()
                .put("type", "LOAD")
                .put("autoplay", true)
                .put("media", media)

            val mediaStatus = sendAndWaitForType(
                input, output, transportId, NS_MEDIA, loadPayload, "MEDIA_STATUS", 8000L
            )
            if (mediaStatus == null) {
                Log.w(TAG, "Geen expliciete MEDIA_STATUS terug van Chromecast; stream mogelijk toch gestart")
            }
        }
        return label
    }

    data class SpotifyWakeResult(
        val accepted: Boolean,
        val deviceId: String = "",
        val detail: String = "",
    )

    fun fadeOutAndStop(host: String, port: Int = 8009, fadeSeconds: Float = 1.5f) {
        withCastSocket(host, port) { _, input, output ->
            sendConnect(output, RECEIVER_ID)
            val status = sendAndWaitForType(
                input, output, RECEIVER_ID, NS_RECEIVER,
                JSONObject().put("type", "GET_STATUS"),
                "RECEIVER_STATUS",
                3500L,
            )
            val volObj = status?.optJSONObject("status")?.optJSONObject("volume")
            val controlType = volObj?.optString("controlType", "") ?: ""
            val startLevel = volObj?.optDouble("level", 0.5) ?: 0.5
            val mediaApp = findMediaApp(status)
            val sessionId = mediaApp?.optString("sessionId", "").orEmpty().ifBlank { lastActiveSessionId }
            val transportId = mediaApp?.optString("transportId", "").orEmpty()

            // Only fade Cast volume when the device actually supports adjustable Cast volume
            // (Google TV Streamer / HDMI-CEC devices often report controlType="fixed")
            val canFadeVolume = controlType != "fixed" && fadeSeconds >= 0.4f && startLevel > 0.05
            if (canFadeVolume) {
                val steps = 4
                val sleepMs = ((fadeSeconds * 1000f) / steps).toLong().coerceIn(80L, 350L)
                for (i in 1..steps) {
                    val lvl = (startLevel * (1.0 - i.toDouble() / steps)).coerceAtLeast(0.02)
                    sendAndWaitForType(
                        input, output, RECEIVER_ID, NS_RECEIVER,
                        JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", lvl)),
                        "RECEIVER_STATUS",
                        600L,
                    )
                    Thread.sleep(sleepMs)
                }
            }

            // 1. Explicitly STOP media playback inside the active media receiver (important for Google TV Streamer!)
            if (transportId.isNotBlank()) {
                runCatching {
                    sendConnect(output, transportId)
                    val mStatus = sendAndWaitForType(
                        input, output, transportId, NS_MEDIA,
                        JSONObject().put("type", "GET_STATUS"),
                        "MEDIA_STATUS",
                        2000L,
                    )
                    val mSessionId = mStatus?.optJSONArray("status")?.optJSONObject(0)?.optInt("mediaSessionId", -1) ?: -1
                    if (mSessionId >= 0) {
                        sendAndWaitForType(
                            input, output, transportId, NS_MEDIA,
                            JSONObject().put("type", "STOP").put("mediaSessionId", mSessionId),
                            "MEDIA_STATUS",
                            2000L,
                        )
                    }
                }
            }

            // 2. STOP the receiver application session and WAIT for RECEIVER_STATUS confirmation
            if (sessionId.isNotBlank()) {
                sendAndWaitForType(
                    input, output, RECEIVER_ID, NS_RECEIVER,
                    JSONObject().put("type", "STOP").put("sessionId", sessionId),
                    "RECEIVER_STATUS",
                    3000L,
                )
            }
            lastActiveSessionId = ""

            // 3. Restore volume if we faded it down
            if (canFadeVolume) {
                sendAndWaitForType(
                    input, output, RECEIVER_ID, NS_RECEIVER,
                    JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", startLevel).put("muted", false)),
                    "RECEIVER_STATUS",
                    1200L,
                )
            }
        }
    }

    fun stop(host: String, port: Int = 8009) {
        fadeOutAndStop(host, port, fadeSeconds = 0f)
    }

    /**
     * Best-effort wake-up of the official Spotify Cast receiver app (CC32E753) on the Chromecast
     * so it re-appears in Spotify Connect after Radio 2 closed it.
     * Captures the device's Spotify Connect `deviceID` from `getInfoResponse` and tries both
     * `addUser` and `setCredentials` handshakes.
     */
    fun wakeSpotifyApp(host: String, port: Int, accessToken: String, clientId: String = ""): SpotifyWakeResult {
        if (accessToken.isBlank()) return SpotifyWakeResult(false, detail = "Geen Spotify access token")
        return runCatching {
            withCastSocket(host, port) { _, input, output ->
                sendConnect(output, RECEIVER_ID)
                val launchPayload = JSONObject()
                    .put("type", "LAUNCH")
                    .put("appId", SPOTIFY_CAST_APP_ID)
                val status = sendAndWaitForType(
                    input, output, RECEIVER_ID, NS_RECEIVER, launchPayload, "RECEIVER_STATUS", 9000L,
                    predicate = { json -> findApp(json, SPOTIFY_CAST_APP_ID) != null },
                ) ?: return@withCastSocket SpotifyWakeResult(false, detail = "Spotify Cast app opende niet op tijd")

                val appObj = findApp(status, SPOTIFY_CAST_APP_ID)
                    ?: return@withCastSocket SpotifyWakeResult(false, detail = "Spotify Cast sessie niet gevonden")
                val transportId = appObj.optString("transportId", "")
                if (transportId.isBlank()) {
                    return@withCastSocket SpotifyWakeResult(false, detail = "Spotify Cast transportId ontbreekt")
                }

                sendConnect(output, transportId)

                val getInfoPayload = JSONObject()
                    .put("remoteName", "Top 2000 Non-Stop")
                    .put("deviceAPI_isGroup", false)
                    .put("version", "2.7.1")
                if (clientId.isNotBlank()) getInfoPayload.put("clientID", clientId)
                sendJson(
                    output, transportId, NS_SPOTIFY,
                    JSONObject().put("type", "getInfo").put("payload", getInfoPayload)
                )

                val infoResp = waitForNamespaceMessage(input, output, NS_SPOTIFY, 3500L) {
                    it.optString("type") == "getInfoResponse"
                }
                val discoveredDeviceId = infoResp?.optJSONObject("payload")?.optString("deviceID", "").orEmpty()

                // 1. Standard Zeroconf addUser handshake
                val addUser = JSONObject()
                    .put("type", "addUser")
                    .put(
                        "payload",
                        JSONObject()
                            .put("blob", accessToken)
                            .put("tokenType", "accesstoken")
                            .put("version", "2.7.1")
                    )
                sendJson(output, transportId, NS_SPOTIFY, addUser)

                val resp = waitForNamespaceMessage(input, output, NS_SPOTIFY, 4000L) {
                    val t = it.optString("type")
                    t == "addUserResponse" || t == "addUserError"
                }
                if (resp != null && resp.optString("type") == "addUserResponse") {
                    val respDevId = resp.optJSONObject("payload")?.optString("deviceID", "").orEmpty()
                        .ifBlank { discoveredDeviceId }
                    Log.i(TAG, "Spotify Cast addUser OK deviceId=$respDevId")
                    return@withCastSocket SpotifyWakeResult(true, deviceId = respDevId, detail = "addUserResponse OK")
                }

                // 2. Fallback: setCredentials handshake used by some Cast / Android TV Spotify receivers
                sendJson(
                    output, transportId, NS_SPOTIFY,
                    JSONObject()
                        .put("type", "setCredentials")
                        .put("credentials", accessToken)
                )
                val credResp = waitForNamespaceMessage(input, output, NS_SPOTIFY, 3000L) {
                    val t = it.optString("type")
                    t == "setCredentialsResponse" || t == "addUserResponse" || t.contains("Error", ignoreCase = true)
                }
                val ok = credResp != null && !credResp.optString("type").contains("Error", ignoreCase = true)
                val detail = resp?.toString() ?: credResp?.toString() ?: "Geen antwoord van Spotify Cast app"
                Log.i(TAG, "Spotify Cast wake result ok=$ok devId=$discoveredDeviceId detail=$detail")
                SpotifyWakeResult(ok, deviceId = discoveredDeviceId, detail = detail.take(140))
            }
        }.getOrElse { e ->
            Log.w(TAG, "Spotify Cast wake mislukt: ${e.message}")
            SpotifyWakeResult(false, detail = e.message ?: "Onbekende fout")
        }
    }

    private fun <T> withCastSocket(
        host: String,
        port: Int,
        block: (SSLSocket, BufferedInputStream, BufferedOutputStream) -> T,
    ): T {
        val rawSocket = WifiNetworkBinder.createWifiSocket(context)
        rawSocket.connect(InetSocketAddress(host, port), 5000)
        val socket = (sslContext.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket).apply {
            soTimeout = 4000
            startHandshake()
        }
        return socket.use { s ->
            val input = BufferedInputStream(s.inputStream)
            val output = BufferedOutputStream(s.outputStream)
            block(s, input, output)
        }
    }

    private fun sendConnect(output: BufferedOutputStream, destinationId: String) {
        sendJson(output, destinationId, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
    }

    private fun sendJson(
        output: BufferedOutputStream,
        destinationId: String,
        namespace: String,
        payload: JSONObject,
    ) {
        CastMessageCodec.writeFramed(
            output,
            CastMessage(
                sourceId = SENDER_ID,
                destinationId = destinationId,
                namespace = namespace,
                payloadUtf8 = payload.toString(),
            )
        )
    }

    private fun sendAndWaitForType(
        input: BufferedInputStream,
        output: BufferedOutputStream,
        destinationId: String,
        namespace: String,
        payload: JSONObject,
        expectedType: String,
        timeoutMs: Long,
        predicate: (JSONObject) -> Boolean = { true },
    ): JSONObject? {
        val reqId = reqCounter.getAndIncrement()
        payload.put("requestId", reqId)
        sendJson(output, destinationId, namespace, payload)

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val msg = try {
                CastMessageCodec.readFramed(input)
            } catch (_: SocketTimeoutException) {
                continue
            } ?: return null

            if (msg.namespace == NS_HEARTBEAT) {
                val hb = runCatching { JSONObject(msg.payloadUtf8) }.getOrNull()
                if (hb?.optString("type") == "PING") {
                    sendJson(output, msg.sourceId.ifBlank { RECEIVER_ID }, NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                }
                continue
            }
            if (msg.payloadType != 0 || msg.payloadUtf8.isBlank()) continue
            val json = runCatching { JSONObject(msg.payloadUtf8) }.getOrNull() ?: continue
            if (json.optString("type") == expectedType && predicate(json)) {
                return json
            }
        }
        return null
    }

    private fun waitForNamespaceMessage(
        input: BufferedInputStream,
        output: BufferedOutputStream,
        namespace: String,
        timeoutMs: Long,
        predicate: (JSONObject) -> Boolean,
    ): JSONObject? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val msg = try {
                CastMessageCodec.readFramed(input)
            } catch (_: SocketTimeoutException) {
                continue
            } ?: return null

            if (msg.namespace == NS_HEARTBEAT) {
                val hb = runCatching { JSONObject(msg.payloadUtf8) }.getOrNull()
                if (hb?.optString("type") == "PING") {
                    sendJson(output, msg.sourceId.ifBlank { RECEIVER_ID }, NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                }
                continue
            }
            if (msg.namespace != namespace || msg.payloadType != 0) continue
            val json = runCatching { JSONObject(msg.payloadUtf8) }.getOrNull() ?: continue
            if (predicate(json)) return json
        }
        return null
    }

    private fun findApp(receiverStatus: JSONObject?, appId: String): JSONObject? {
        val apps = receiverStatus?.optJSONObject("status")?.optJSONArray("applications") ?: return null
        for (i in 0 until apps.length()) {
            val app = apps.optJSONObject(i) ?: continue
            if (app.optString("appId") == appId) return app
        }
        return null
    }

    private fun findMediaApp(receiverStatus: JSONObject?): JSONObject? {
        val apps = receiverStatus?.optJSONObject("status")?.optJSONArray("applications") ?: return null
        // Prefer our Default Media Receiver (CC1AD845) over Backdrop / idle screens
        for (i in 0 until apps.length()) {
            val app = apps.optJSONObject(i) ?: continue
            if (app.optString("appId") == DEFAULT_MEDIA_RECEIVER_APP_ID) return app
        }
        for (i in 0 until apps.length()) {
            val app = apps.optJSONObject(i) ?: continue
            if (!app.optBoolean("isIdleScreen", false) && app.optString("sessionId", "").isNotBlank()) {
                return app
            }
        }
        return null
    }

    private fun getLocalIpForTarget(targetIp: String): String {
        runCatching {
            DatagramSocket().use { s ->
                s.connect(InetAddress.getByName(targetIp), 8009)
                val local = s.localAddress?.hostAddress
                if (!local.isNullOrBlank() && !local.startsWith("127.")) return local
            }
        }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        }
        return "127.0.0.1"
    }

    companion object {
        private const val TAG = "ChromecastController"
        private const val SENDER_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val NS_SPOTIFY = "urn:x-cast:com.spotify.chromecast.secure.v1"
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        const val SPOTIFY_CAST_APP_ID = "CC32E753"
    }
}
