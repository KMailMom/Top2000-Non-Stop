package nl.top2000.radio2skipper.dlna

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import nl.top2000.radio2skipper.model.DlnaDeviceInfo
import nl.top2000.radio2skipper.net.WifiNetworkBinder
import nl.top2000.radio2skipper.sonos.SonosController
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI
import java.net.URL

/**
 * Generic DLNA / UPnP MediaRenderer controller for Wi-Fi speakers & receivers
 * (Denon/HEOS, Yamaha MusicCast, WiiM, Bluesound, Bose, JBL, Smart TVs, etc.).
 * Plays the delayed NPO Radio 2 MP3 stream via standard UPnP AVTransport:1.
 */
class DlnaController(private val context: Context) {

    fun discoverRenderers(): List<DlnaDeviceInfo> {
        val locations = LinkedHashSet<String>()

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("Radio2DlnaSSDP")?.apply {
            setReferenceCounted(true)
            runCatching { acquire() }
        }

        try {
            val query = (
                "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)

            DatagramSocket().use { socket ->
                socket.soTimeout = 700
                socket.broadcast = true
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    socket.send(DatagramPacket(query, query.size, group, 1900))
                }
                val buf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + 2600L
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val resp = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val locLine = resp.lineSequence().firstOrNull {
                            it.trim().startsWith("LOCATION:", ignoreCase = true)
                        }
                        val loc = locLine?.substringAfter(':')?.trim()
                        if (!loc.isNullOrBlank()) locations.add(loc)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DLNA discovery fout: ${e.message}")
        } finally {
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }

        val devices = mutableListOf<DlnaDeviceInfo>()
        val seenControlUrls = HashSet<String>()

        for (loc in locations) {
            runCatching {
                val info = parseDeviceDescription(loc)
                if (info != null && seenControlUrls.add(info.avTransportUrl)) {
                    devices.add(info)
                }
            }
        }
        return devices.sortedBy { it.name.lowercase() }
    }

    private fun parseDeviceDescription(locationUrl: String): DlnaDeviceInfo? {
        val xml = httpGet(locationUrl)
        val friendlyName = SonosController.extractXmlTagTextStatic(xml, "friendlyName")?.trim()
            ?.takeIf { it.isNotBlank() } ?: return null
        val manufacturer = SonosController.extractXmlTagTextStatic(xml, "manufacturer")?.trim().orEmpty()

        val avControlRel = findServiceControlUrl(xml, "urn:schemas-upnp-org:service:AVTransport:1")
            ?: return null
        val rendControlRel = findServiceControlUrl(xml, "urn:schemas-upnp-org:service:RenderingControl:1").orEmpty()

        val baseUri = URI(locationUrl)
        val avTransportUrl = baseUri.resolve(avControlRel).toString()
        val renderingUrl = if (rendControlRel.isNotBlank()) baseUri.resolve(rendControlRel).toString() else ""
        val ip = runCatching { URL(locationUrl).host }.getOrDefault("")

        return DlnaDeviceInfo(
            name = friendlyName,
            manufacturer = manufacturer,
            ip = ip,
            avTransportUrl = avTransportUrl,
            renderingControlUrl = renderingUrl,
        )
    }

    fun playRadio(
        device: DlnaDeviceInfo,
        localPort: Int,
        useDelayedStream: Boolean,
        directStreamUrl: String,
    ): String {
        val isSonos = device.manufacturer.contains("Sonos", ignoreCase = true)
        val (streamUri, label) = if (useDelayedStream) {
            val lanIp = getLocalIpForTarget(device.ip)
            val uri = if (isSonos) {
                "x-rincon-mp3radio://$lanIp:$localPort/radio.mp3"
            } else {
                "http://$lanIp:$localPort/radio.mp3"
            }
            uri to "Vertraagde stream ($lanIp:$localPort)"
        } else {
            val uri = if (isSonos) {
                "x-rincon-mp3radio://" + directStreamUrl.removePrefix("https://").removePrefix("http://")
            } else {
                directStreamUrl
            }
            uri to "Directe NPO Radio 2 stream"
        }

        val meta = if (isSonos) {
            """<DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:r="urn:schemas-rinconnetworks-com:metadata-1-0/" xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"><item id="R:0/0/0" parentID="R:0/0" restricted="true"><dc:title>NPO Radio 2 (Live)</dc:title><upnp:class>object.item.audioItem.audioBroadcast</upnp:class><desc id="cdudn" nameSpace="urn:schemas-rinconnetworks-com:metadata-1-0/">SA_RINCON65031_</desc></item></DIDL-Lite>"""
        } else {
            """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>NPO Radio 2 (Live)</dc:title><upnp:class>object.item.audioItem.audioBroadcast</upnp:class><res protocolInfo="http-get:*:audio/mpeg:*">${xmlEscape(streamUri)}</res></item></DIDL-Lite>"""
        }

        soapCall(
            controlUrl = device.avTransportUrl,
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "SetAVTransportURI",
            bodyXml = "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(streamUri)}</CurrentURI><CurrentURIMetaData>${xmlEscape(meta)}</CurrentURIMetaData>",
        )
        soapCall(
            controlUrl = device.avTransportUrl,
            service = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "Play",
            bodyXml = "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
        return label
    }

    fun stop(device: DlnaDeviceInfo) {
        runCatching {
            soapCall(
                controlUrl = device.avTransportUrl,
                service = "urn:schemas-upnp-org:service:AVTransport:1",
                action = "Stop",
                bodyXml = "<InstanceID>0</InstanceID>",
            )
        }
    }

    private fun findServiceControlUrl(xml: String, serviceType: String): String? {
        val serviceBlocks = Regex("<service>([\\s\\S]*?)</service>", RegexOption.IGNORE_CASE).findAll(xml)
        for (block in serviceBlocks) {
            val content = block.groupValues[1]
            if (content.contains(serviceType, ignoreCase = true)) {
                return SonosController.extractXmlTagTextStatic(content, "controlURL")?.trim()
            }
        }
        return null
    }

    private fun getLocalIpForTarget(targetIp: String): String {
        val targetPrefix = targetIp.split(".").take(3).joinToString(".")
        val candidates = mutableListOf<String>()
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
                        if (host != "0.0.0.0") candidates.add(host)
                    }
                }
            }
        }
        candidates.firstOrNull { it.startsWith("$targetPrefix.") }?.let { return it }
        candidates.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }?.let { return it }
        return candidates.firstOrNull() ?: "127.0.0.1"
    }

    private fun soapCall(controlUrl: String, service: String, action: String, bodyXml: String): String {
        val envelope = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service">$bodyXml</u:$action></s:Body></s:Envelope>"""
        val conn = WifiNetworkBinder.openWifiHttpConnection(context, URL(controlUrl)).apply {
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
                val errCode = SonosController.extractXmlTagTextStatic(text, "errorCode")
                throw IllegalStateException("DLNA $action HTTP $code (${errCode ?: text.take(120)})")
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

    companion object {
        private const val TAG = "DlnaController"
    }
}
