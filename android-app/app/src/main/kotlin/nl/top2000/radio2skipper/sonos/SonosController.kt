package nl.top2000.radio2skipper.sonos

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import android.util.Xml
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.model.SonosFavoriteInfo
import nl.top2000.radio2skipper.model.SonosSpeakerInfo
import nl.top2000.radio2skipper.net.WifiNetworkBinder
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Pure-Kotlin Sonos local Wi-Fi UPnP/SOAP controller.
 * Works for unlimited users with zero Spotify Developer API limits by driving Sonos Favorites directly.
 */
class SonosController(private val context: Context) {

    private val lock = Any()
    private var loadedFavoriteTitle: String = ""
    private var loadedSpeakerIp: String = ""
    private var lastSavedVolume: Int? = null
    private var savedQueueTrack1Based: Int? = null
    private var savedRelTime: String = ""
    private var savedTrackTitle: String = ""

    fun getLocalIpForTarget(targetIp: String): String {
        val targetPrefix = targetIp.split(".").take(3).joinToString(".")
        val ipv4Candidates = mutableListOf<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (host != "0.0.0.0") {
                            ipv4Candidates.add(host)
                        }
                    }
                }
            }
        }

        // Prefer the IPv4 address in the exact same /24 subnet as the Sonos speaker (e.g. 192.168.2.x)
        ipv4Candidates.firstOrNull { it.startsWith("$targetPrefix.") }?.let { return it }
        // Next prefer private LAN IPv4 addresses (192.168.x.x / 10.x.x.x / 172.16-31.x.x)
        ipv4Candidates.firstOrNull {
            it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.")
        }?.let { return it }
        ipv4Candidates.firstOrNull()?.let { return it }

        // Last resort: DatagramSocket with ::ffff: stripping
        val sock = DatagramSocket()
        return try {
            sock.connect(InetAddress.getByName(targetIp), 1400)
            val raw = sock.localAddress.hostAddress ?: "127.0.0.1"
            raw.removePrefix("::ffff:")
        } finally {
            sock.close()
        }
    }

    fun discoverSpeakers(manualIp: String = ""): List<SonosSpeakerInfo> {
        val foundIps = LinkedHashSet<String>()
        if (manualIp.isNotBlank()) foundIps.add(manualIp.trim())

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("Radio2SonosSSDP")?.apply {
            setReferenceCounted(true)
            runCatching { acquire() }
        }

        try {
            val ssdpQuery = (
                "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)

            DatagramSocket().use { socket ->
                socket.soTimeout = 700
                socket.broadcast = true
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    socket.send(DatagramPacket(ssdpQuery, ssdpQuery.size, group, 1900))
                }
                val buf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + 2600L
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val resp = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        if (resp.contains("Sonos", ignoreCase = true) || resp.contains("ZonePlayer", ignoreCase = true)) {
                            packet.address.hostAddress?.let { foundIps.add(it) }
                        }
                    } catch (_: Exception) {
                        // Socket timeout slice
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "SSDP discovery warning: ${e.message}")
        } finally {
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }

        val firstIp = foundIps.firstOrNull() ?: return emptyList()
        val fromTopology = runCatching { queryZoneGroups(firstIp) }.getOrDefault(emptyList())
        if (fromTopology.isNotEmpty()) return fromTopology

        // Fallback: build basic entries directly from discovered IPs
        return foundIps.mapNotNull { ip ->
            val name = runCatching { fetchRoomName(ip) }.getOrNull() ?: return@mapNotNull null
            val vol = runCatching { getVolume(ip) }.getOrDefault(25)
            SonosSpeakerInfo(name = name, ip = ip, groupLabel = name, volume = vol)
        }.sortedBy { it.groupLabel.lowercase() }
    }

    private fun queryZoneGroups(anySpeakerIp: String): List<SonosSpeakerInfo> {
        val soap = soapCall(
            ip = anySpeakerIp,
            path = "/ZoneGroupTopology/Control",
            service = "urn:schemas-upnp-org:service:ZoneGroupTopology:1",
            action = "GetZoneGroupState",
            bodyXml = "",
        )
        val innerXml = extractXmlTagText(soap, "ZoneGroupState") ?: return emptyList()
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(innerXml))

        val speakers = mutableListOf<SonosSpeakerInfo>()
        var currentCoordinatorUuid = ""
        var currentCoordinatorIp = ""
        var currentCoordinatorName = ""
        val currentRoomNames = LinkedHashSet<String>()
        var inZoneGroup = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "ZoneGroup" -> {
                            inZoneGroup = true
                            currentCoordinatorUuid = parser.getAttributeValue(null, "Coordinator") ?: ""
                            currentCoordinatorIp = ""
                            currentCoordinatorName = ""
                            currentRoomNames.clear()
                        }
                        "ZoneGroupMember" -> if (inZoneGroup) {
                            val invisible = parser.getAttributeValue(null, "Invisible")
                            if (invisible != "1") {
                                val uuid = parser.getAttributeValue(null, "UUID") ?: ""
                                val zoneName = parser.getAttributeValue(null, "ZoneName") ?: ""
                                val location = parser.getAttributeValue(null, "Location") ?: ""
                                val ip = runCatching { URL(location).host }.getOrDefault("")
                                if (zoneName.isNotBlank()) currentRoomNames.add(zoneName)
                                if (uuid == currentCoordinatorUuid && ip.isNotBlank()) {
                                    currentCoordinatorIp = ip
                                    currentCoordinatorName = zoneName
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "ZoneGroup" && inZoneGroup) {
                        if (currentCoordinatorIp.isNotBlank() && currentRoomNames.isNotEmpty()) {
                            val label = currentRoomNames.sorted().joinToString(" + ")
                            val vol = runCatching { getVolume(currentCoordinatorIp) }.getOrDefault(25)
                            speakers.add(
                                SonosSpeakerInfo(
                                    name = currentCoordinatorName.ifBlank { label },
                                    ip = currentCoordinatorIp,
                                    groupLabel = label,
                                    volume = vol,
                                )
                            )
                        }
                        inZoneGroup = false
                    }
                }
            }
            event = parser.next()
        }
        return speakers.sortedBy { it.groupLabel.lowercase() }
    }

    private fun fetchRoomName(ip: String): String {
        val xml = httpGet("http://$ip:1400/xml/device_description.xml")
        return extractXmlTagText(xml, "roomName") ?: "Sonos ($ip)"
    }

    fun listFavorites(speakerIp: String): List<SonosFavoriteInfo> {
        val soap = soapCall(
            ip = speakerIp,
            path = "/MediaServer/ContentDirectory/Control",
            service = "urn:schemas-upnp-org:service:ContentDirectory:1",
            action = "Browse",
            bodyXml = """
                <ObjectID>FV:2</ObjectID>
                <BrowseFlag>BrowseDirectChildren</BrowseFlag>
                <Filter>*</Filter>
                <StartingIndex>0</StartingIndex>
                <RequestedCount>100</RequestedCount>
                <SortCriteria></SortCriteria>
            """.trimIndent(),
        )
        val didl = extractXmlTagText(soap, "Result") ?: return emptyList()
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(didl))

        val items = mutableListOf<SonosFavoriteInfo>()
        var inItem = false
        var title = ""
        var uri = ""
        var meta = ""
        var currentTag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name ?: ""
                    if (currentTag == "item") {
                        inItem = true
                        title = ""
                        uri = ""
                        meta = ""
                    }
                }
                XmlPullParser.TEXT -> if (inItem) {
                    val txt = parser.text ?: ""
                    when {
                        currentTag == "title" || currentTag.endsWith(":title") -> title += txt
                        currentTag == "res" || currentTag.endsWith(":res") -> uri += txt
                        currentTag == "resMD" || currentTag.endsWith(":resMD") -> meta += txt
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "item" && inItem) {
                        val cleanUri = uri.trim()
                        val cleanTitle = title.trim()
                        if (cleanUri.isNotEmpty() && cleanTitle.isNotEmpty()) {
                            items.add(
                                SonosFavoriteInfo(
                                    title = cleanTitle,
                                    uri = cleanUri,
                                    metaData = meta.trim(),
                                    isSpotify = cleanUri.contains("spotify", ignoreCase = true),
                                )
                            )
                        }
                        inItem = false
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        return items.sortedByDescending { it.isSpotify }
    }

    fun getVolume(speakerIp: String): Int {
        return runCatching {
            val resp = soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/GroupRenderingControl/Control",
                service = "urn:schemas-upnp-org:service:GroupRenderingControl:1",
                action = "GetGroupVolume",
                bodyXml = "<InstanceID>0</InstanceID>",
            )
            extractXmlTagText(resp, "CurrentVolume")?.toIntOrNull()
        }.getOrNull() ?: runCatching {
            val resp = soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/RenderingControl/Control",
                service = "urn:schemas-upnp-org:service:RenderingControl:1",
                action = "GetVolume",
                bodyXml = "<InstanceID>0</InstanceID><Channel>Master</Channel>",
            )
            extractXmlTagText(resp, "CurrentVolume")?.toIntOrNull()
        }.getOrNull() ?: 25
    }

    fun setVolume(speakerIp: String, volume: Int): Int {
        val v = volume.coerceIn(0, 100)
        synchronized(lock) {
            setVolumeRaw(speakerIp, v)
            if (v > 2) lastSavedVolume = v
        }
        return v
    }

    private fun setVolumeRaw(speakerIp: String, volume: Int) {
        val v = volume.coerceIn(0, 100)
        val ok = runCatching {
            soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/GroupRenderingControl/Control",
                service = "urn:schemas-upnp-org:service:GroupRenderingControl:1",
                action = "SetGroupVolume",
                bodyXml = "<InstanceID>0</InstanceID><DesiredVolume>$v</DesiredVolume>",
            )
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching {
                soapCall(
                    ip = speakerIp,
                    path = "/MediaRenderer/RenderingControl/Control",
                    service = "urn:schemas-upnp-org:service:RenderingControl:1",
                    action = "SetVolume",
                    bodyXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$v</DesiredVolume>",
                )
            }
        }
    }

    private fun fadeVolume(speakerIp: String, fromVol: Int, toVol: Int, durationSeconds: Float) {
        if (fromVol == toVol || durationSeconds <= 0.05f) {
            setVolumeRaw(speakerIp, toVol)
            return
        }
        val steps = (durationSeconds * 10f).toInt().coerceIn(4, 12)
        val sleepMs = ((durationSeconds * 1000f) / steps).toLong().coerceAtLeast(30L)
        for (i in 1..steps) {
            val frac = i.toFloat() / steps
            val v = (fromVol + (toVol - fromVol) * frac).roundToInt()
            setVolumeRaw(speakerIp, v)
            Thread.sleep(sleepMs)
        }
    }

    private fun captureQueueResumeState(speakerIp: String) {
        if (loadedFavoriteTitle.isBlank() || loadedSpeakerIp != speakerIp) return
        runCatching {
            val resp = soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "GetPositionInfo",
                bodyXml = "<InstanceID>0</InstanceID>",
            )
            val trackUri = extractXmlTagText(resp, "TrackURI") ?: ""
            if (trackUri.contains("radio.mp3") || trackUri.startsWith("x-rincon-mp3radio")) return
            val trackNum = extractXmlTagText(resp, "Track")?.toIntOrNull() ?: 0
            val relTime = extractXmlTagText(resp, "RelTime") ?: ""
            val meta = extractXmlTagText(resp, "TrackMetaData") ?: ""
            val title = extractXmlTagText(meta, "dc:title") ?: extractXmlTagText(meta, "title") ?: ""
            if (trackNum >= 1) {
                savedQueueTrack1Based = trackNum
                savedRelTime = if (relTime.contains(":") && relTime != "NOT_IMPLEMENTED") relTime else ""
                savedTrackTitle = title
            }
        }
    }

    fun playRadio(
        speakerIp: String,
        localPort: Int,
        useDelayedStream: Boolean,
        directStreamUrl: String,
        fadeSeconds: Float,
    ): String {
        synchronized(lock) {
            val curVol = getVolume(speakerIp)
            val targetVol = if (curVol > 2) curVol else (lastSavedVolume ?: 25)
            if (curVol > 2) lastSavedVolume = curVol

            val (uri, label) = if (useDelayedStream) {
                val lanIp = getLocalIpForTarget(speakerIp)
                "x-rincon-mp3radio://$lanIp:$localPort/radio.mp3" to "Vertraagde stream ($lanIp:$localPort)"
            } else {
                val clean = directStreamUrl.removePrefix("https://").removePrefix("http://")
                "x-rincon-mp3radio://$clean" to "Directe NPO Radio 2 stream"
            }

            val halfFade = (fadeSeconds * 0.5f).coerceIn(0.3f, 2.5f)
            try {
                if (curVol > 2) fadeVolume(speakerIp, curVol, 0, halfFade)
                captureQueueResumeState(speakerIp)

                val didlMeta = buildRadioDidlMetadata("NPO Radio 2 (Live)")
                setAvTransportUri(speakerIp, uri, didlMeta)
                sendPlay(speakerIp)
                Thread.sleep(250)
                fadeVolume(speakerIp, 0, targetVol, halfFade)
                return label
            } catch (e: Exception) {
                setVolumeRaw(speakerIp, targetVol)
                throw e
            }
        }
    }

    fun playFavorite(
        speakerIp: String,
        favoriteTitle: String,
        resumeTrack: Boolean,
        fadeSeconds: Float,
    ): String {
        synchronized(lock) {
            val favs = listFavorites(speakerIp)
            val chosen = favs.firstOrNull { it.title.equals(favoriteTitle.trim(), ignoreCase = true) }
                ?: throw IllegalStateException("Sonos Favoriet '$favoriteTitle' niet gevonden.")

            val curVol = getVolume(speakerIp)
            val targetVol = if (curVol > 2) curVol else (lastSavedVolume ?: 25)
            if (curVol > 2) lastSavedVolume = curVol

            val halfFade = (fadeSeconds * 0.5f).coerceIn(0.3f, 2.5f)
            var detail = "op shuffle"
            var queueErrorMsg = ""
            try {
                if (curVol > 2) fadeVolume(speakerIp, curVol, 0, halfFade)

                val queueSuccess = runCatching {
                    val alreadyLoaded = loadedFavoriteTitle.equals(chosen.title, ignoreCase = true) &&
                        loadedSpeakerIp == speakerIp &&
                        getQueueSize(speakerIp) > 0

                    if (!alreadyLoaded) {
                        clearQueue(speakerIp)
                        addUriToQueue(speakerIp, chosen.uri, chosen.metaData)
                        loadedFavoriteTitle = chosen.title
                        loadedSpeakerIp = speakerIp
                        savedQueueTrack1Based = null
                        savedRelTime = ""
                        savedTrackTitle = ""
                    }

                    val qSize = getQueueSize(speakerIp)
                    if (qSize <= 0) throw IllegalStateException("Queue leeg")

                    // Switch transport to queue
                    val rinconUuid = getLocalUuid(speakerIp)
                    if (rinconUuid.isNotBlank()) {
                        setAvTransportUri(speakerIp, "x-rincon-queue:$rinconUuid#0", "")
                    }
                    runCatching { setPlayMode(speakerIp, "SHUFFLE") }

                    val savedIdx = savedQueueTrack1Based
                    val canResume = resumeTrack && alreadyLoaded && savedIdx != null && savedIdx in 1..qSize
                    if (canResume && savedIdx != null) {
                        seek(speakerIp, "TRACK_NR", savedIdx.toString())
                        sendPlay(speakerIp)
                        if (savedRelTime.isNotBlank() && savedRelTime != "0:00:00") {
                            Thread.sleep(350)
                            runCatching { seek(speakerIp, "REL_TIME", savedRelTime) }
                        }
                        runCatching { setPlayMode(speakerIp, "SHUFFLE") }
                        detail = if (savedTrackTitle.isNotBlank()) {
                            "hervat '$savedTrackTitle' op $savedRelTime (shuffle)"
                        } else {
                            "hervat op ${savedRelTime.ifBlank { "vorige nummer" }} (shuffle)"
                        }
                    } else {
                        val pick = if (qSize > 1) {
                            val candidates = (1..qSize).filter { it != savedIdx }
                            candidates[Random.nextInt(candidates.size)]
                        } else 1
                        seek(speakerIp, "TRACK_NR", pick.toString())
                        sendPlay(speakerIp)
                        Thread.sleep(200)
                        runCatching { setPlayMode(speakerIp, "SHUFFLE") }
                        detail = "willekeurig nummer (shuffle)"
                    }
                    true
                }.onFailure { err ->
                    queueErrorMsg = err.message ?: err.javaClass.simpleName
                    Log.w(TAG, "Sonos queue fout voor '${chosen.title}': $queueErrorMsg")
                }.getOrDefault(false)

                if (!queueSuccess) {
                    if (chosen.uri.startsWith("x-rincon-cpcontainer:")) {
                        throw IllegalStateException(
                            "Kon Spotify-lijst '${chosen.title}' niet in Sonos-wachtrij zetten: $queueErrorMsg"
                        )
                    }
                    setAvTransportUri(speakerIp, chosen.uri, chosen.metaData)
                    sendPlay(speakerIp)
                    detail = "direct gestart"
                }

                Thread.sleep(250)
                fadeVolume(speakerIp, 0, targetVol, halfFade)
                return detail
            } catch (e: Exception) {
                setVolumeRaw(speakerIp, targetVol)
                throw e
            }
        }
    }

    fun getNowPlaying(speakerIp: String): NowPlayingInfo? {
        return runCatching {
            val resp = soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "GetPositionInfo",
                bodyXml = "<InstanceID>0</InstanceID>",
            )
            val trackUri = extractXmlTagText(resp, "TrackURI") ?: ""
            if (trackUri.contains("radio.mp3") || trackUri.startsWith("x-rincon-mp3radio")) {
                return null
            }
            val meta = extractXmlTagText(resp, "TrackMetaData") ?: ""
            if (meta.isBlank() || meta == "NOT_IMPLEMENTED") return null
            val title = extractXmlTagText(meta, "title")?.trim().orEmpty()
            val artist = extractXmlTagText(meta, "creator")?.trim().orEmpty()
            val rawArt = extractXmlTagText(meta, "albumArtURI")?.trim().orEmpty()
            val artUrl = when {
                rawArt.startsWith("http://") || rawArt.startsWith("https://") ->
                    nl.top2000.radio2skipper.data.NowPlayingFetcher.upgradeArtworkUrl(rawArt)
                rawArt.startsWith("/") -> "http://$speakerIp:1400$rawArt"
                else -> ""
            }
            if (title.isBlank() && artist.isBlank()) return null
            NowPlayingInfo(
                source = if (trackUri.contains("spotify", ignoreCase = true)) "Spotify op Sonos" else "Sonos",
                title = title,
                artist = artist,
                artworkUrl = artUrl,
            )
        }.getOrNull()
    }

    fun pause(speakerIp: String) {
        synchronized(lock) {
            captureQueueResumeState(speakerIp)
            runCatching {
                soapCall(
                    ip = speakerIp,
                    path = "/MediaRenderer/AVTransport/Control",
                    service = "urn:schemas-upnp-org:service:AVTransport:1",
                    action = "Pause",
                    bodyXml = "<InstanceID>0</InstanceID>",
                )
            }
        }
    }

    fun nextTrack(speakerIp: String) {
        synchronized(lock) {
            runCatching {
                soapCall(
                    ip = speakerIp,
                    path = "/MediaRenderer/AVTransport/Control",
                    service = "urn:schemas-upnp-org:service:AVTransport:1",
                    action = "Next",
                    bodyXml = "<InstanceID>0</InstanceID>",
                )
            }
        }
    }

    fun previousTrack(speakerIp: String) {
        synchronized(lock) {
            runCatching {
                soapCall(
                    ip = speakerIp,
                    path = "/MediaRenderer/AVTransport/Control",
                    service = "urn:schemas-upnp-org:service:AVTransport:1",
                    action = "Previous",
                    bodyXml = "<InstanceID>0</InstanceID>",
                )
            }
        }
    }

    private fun getLocalUuid(speakerIp: String): String {
        val xml = httpGet("http://$speakerIp:1400/xml/device_description.xml")
        val udn = extractXmlTagText(xml, "UDN") ?: return ""
        return udn.removePrefix("uuid:")
    }

    private fun getQueueSize(speakerIp: String): Int {
        val resp = soapCall(
            ip = speakerIp,
            path = "/MediaServer/ContentDirectory/Control",
            service = "urn:schemas-upnp-org:service:ContentDirectory:1",
            action = "Browse",
            bodyXml = """
                <ObjectID>Q:0</ObjectID>
                <BrowseFlag>BrowseDirectChildren</BrowseFlag>
                <Filter>dc:title</Filter>
                <StartingIndex>0</StartingIndex>
                <RequestedCount>1</RequestedCount>
                <SortCriteria></SortCriteria>
            """.trimIndent(),
        )
        return extractXmlTagText(resp, "TotalMatches")?.toIntOrNull() ?: 0
    }

    private fun clearQueue(speakerIp: String) {
        soapCall(
            ip = speakerIp,
            path = "/MediaRenderer/AVTransport/Control",
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "RemoveAllTracksFromQueue",
            bodyXml = "<InstanceID>0</InstanceID>",
        )
    }

    private fun addUriToQueue(speakerIp: String, uri: String, meta: String) {
        soapCall(
            ip = speakerIp,
            path = "/MediaRenderer/AVTransport/Control",
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "AddURIToQueue",
            bodyXml = """
                <InstanceID>0</InstanceID>
                <EnqueuedURI>${xmlEscape(uri)}</EnqueuedURI>
                <EnqueuedURIMetaData>${xmlEscape(meta)}</EnqueuedURIMetaData>
                <DesiredFirstTrackNumberEnqueued>0</DesiredFirstTrackNumberEnqueued>
                <EnqueueAsNext>0</EnqueueAsNext>
            """.trimIndent(),
        )
    }

    private fun setAvTransportUri(speakerIp: String, uri: String, meta: String) {
        try {
            soapCall(
                ip = speakerIp,
                path = "/MediaRenderer/AVTransport/Control",
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "SetAVTransportURI",
                bodyXml = "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(uri)}</CurrentURI><CurrentURIMetaData>${xmlEscape(meta)}</CurrentURIMetaData>",
            )
        } catch (e: Exception) {
            throw IllegalStateException("${e.message} [URI=$uri]", e)
        }
    }

    private fun setPlayMode(speakerIp: String, mode: String) {
        soapCall(
            ip = speakerIp,
            path = "/MediaRenderer/AVTransport/Control",
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "SetPlayMode",
            bodyXml = "<InstanceID>0</InstanceID><NewPlayMode>$mode</NewPlayMode>",
        )
    }

    private fun seek(speakerIp: String, unit: String, target: String) {
        soapCall(
            ip = speakerIp,
            path = "/MediaRenderer/AVTransport/Control",
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "Seek",
            bodyXml = "<InstanceID>0</InstanceID><Unit>$unit</Unit><Target>$target</Target>",
        )
    }

    private fun sendPlay(speakerIp: String) {
        soapCall(
            ip = speakerIp,
            path = "/MediaRenderer/AVTransport/Control",
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "Play",
            bodyXml = "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
    }

    private fun buildRadioDidlMetadata(title: String): String =
        """<DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:r="urn:schemas-rinconnetworks-com:metadata-1-0/" xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"><item id="R:0/0/0" parentID="R:0/0" restricted="true"><dc:title>${xmlEscape(title)}</dc:title><upnp:class>object.item.audioItem.audioBroadcast</upnp:class><desc id="cdudn" nameSpace="urn:schemas-rinconnetworks-com:metadata-1-0/">SA_RINCON65031_</desc></item></DIDL-Lite>"""

    private fun soapCall(
        ip: String,
        path: String,
        service: String,
        action: String,
        bodyXml: String,
    ): String {
        val envelope = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service">$bodyXml</u:$action></s:Body></s:Envelope>"""

        val conn = WifiNetworkBinder.openWifiHttpConnection(context, URL("http://$ip:1400$path")).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 6000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPAction", "\"$service#$action\"")
        }
        try {
            conn.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val upnpCode = extractXmlTagText(text, "errorCode")
                val suffix = if (upnpCode != null) "UPnP Error $upnpCode" else text.take(180)
                throw IllegalStateException("Sonos SOAP $action HTTP $code ($suffix)")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(url: String): String {
        val conn = WifiNetworkBinder.openWifiHttpConnection(context, URL(url)).apply {
            connectTimeout = 3000
            readTimeout = 4000
        }
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun extractXmlTagText(xml: String, tagName: String): String? =
        extractXmlTagTextStatic(xml, tagName)

    companion object {
        private const val TAG = "SonosController"
        private val XML_ENTITY_REGEX = Regex("&(lt|gt|quot|apos|amp);")

        /** Single-pass XML entity unescaping so double-escaped fields like <r:resMD> stay intact. */
        fun unescapeXmlOnce(s: String): String =
            XML_ENTITY_REGEX.replace(s) { m ->
                when (m.groupValues[1]) {
                    "lt" -> "<"
                    "gt" -> ">"
                    "quot" -> "\""
                    "apos" -> "'"
                    "amp" -> "&"
                    else -> m.value
                }
            }

        fun extractXmlTagTextStatic(xml: String, tagName: String): String? {
            val regex = Regex("<(?:[a-zA-Z0-9_]+:)?${Regex.escape(tagName)}(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[a-zA-Z0-9_]+:)?${Regex.escape(tagName)}>")
            val match = regex.find(xml) ?: return null
            return unescapeXmlOnce(match.groupValues[1])
        }
    }
}
