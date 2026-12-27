package top.aryun.cloudmusic.player

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import top.aryun.cloudmusic.util.NPLogger
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit

/** 搜到的 DLNA MediaRenderer。 */
data class DlnaDevice(
    val name: String,
    val controlUrl: String,
    val location: String,
)

/**
 * 极简 DLNA 投屏：SSDP 搜索 MediaRenderer，读设备描述里的 AVTransport controlURL，
 * 再发 SetAVTransportURI / Play / Stop 三个 SOAP 动作。
 *
 * 参考 md3Music 的投屏能力与交互；这里直接使用标准 UPnP AVTransport，
 * 不依赖额外的 DLNA 库。只负责把当前歌曲 URL 交给设备播放，播放进度控制仍以设备端为准。
 */
object DlnaCaster {
    private const val TAG = "DlnaCaster"
    private const val SEARCH_TARGET = "urn:schemas-upnp-org:device:MediaRenderer:1"
    private const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    suspend fun discover(context: Context): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wifi?.createMulticastLock("cloudmusic-dlna")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        val socket = try {
            DatagramSocket()
        } catch (e: Exception) {
            lock?.release()
            return@withContext emptyList()
        }
        try {
            socket.soTimeout = 500
            val message = buildString {
                append("M-SEARCH * HTTP/1.1\r\n")
                append("HOST: 239.255.255.250:1900\r\n")
                append("MAN: \"ssdp:discover\"\r\n")
                append("MX: 2\r\n")
                append("ST: $SEARCH_TARGET\r\n")
                append("\r\n")
            }
            val address = InetAddress.getByName("239.255.255.250")
            socket.send(DatagramPacket(message.toByteArray(Charsets.UTF_8), message.length, address, 1900))

            val locations = LinkedHashSet<String>()
            val deadline = System.currentTimeMillis() + 3_000L
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    NPLogger.w(TAG, "SSDP 接收失败：${e.message}")
                    break
                }
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                text.lineSequence()
                    .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                    ?.substringAfter(':', "")
                    ?.trim()
                    ?.takeIf { it.startsWith("http", ignoreCase = true) }
                    ?.let { locations.add(it) }
            }
            locations.mapNotNull { location ->
                runCatching { fetchDevice(location) }.getOrNull()
            }.distinctBy { it.controlUrl }
        } catch (e: Exception) {
            NPLogger.w(TAG, "DLNA 搜索失败：${e.message}")
            emptyList()
        } finally {
            runCatching { socket.close() }
            runCatching { lock?.release() }
        }
    }

    private fun fetchDevice(location: String): DlnaDevice? {
        val request = Request.Builder().url(location).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val xml = response.body?.string().orEmpty()
            val friendlyName = Regex("<friendlyName>(.*?)</friendlyName>", RegexOption.DOT_MATCHES_ALL)
                .find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            val service = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml)
                .map { it.groupValues[1] }
                .firstOrNull { it.contains("AVTransport") }
                ?: return null
            val control = Regex("<controlURL>(.*?)</controlURL>", RegexOption.DOT_MATCHES_ALL)
                .find(service)?.groupValues?.get(1)?.trim()?.replace("&amp;", "&")
                ?: return null
            if (control.isBlank()) return null
            val controlUrl = URL(URL(location), control).toString()
            return DlnaDevice(
                name = friendlyName.ifBlank { URL(location).host },
                controlUrl = controlUrl,
                location = location,
            )
        }
    }

    /** 把当前媒体直链交给设备播放。 */
    suspend fun cast(
        device: DlnaDevice,
        mediaUrl: String,
        title: String,
        artist: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching { stop(device) }
            val didl = buildDidl(mediaUrl, title, artist)
            val setUri = runCatching { setTransportUri(device, mediaUrl, didl) }
            if (setUri.isFailure) {
                // 部分设备对 DIDL protocolInfo 很挑，退化成不带 metadata
                setTransportUri(device, mediaUrl, "")
            }
            play(device)
        }
    }

    suspend fun stop(device: DlnaDevice): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { sendSoap(device, "Stop", "<u:Stop xmlns:u=\"$AV_TRANSPORT\"><InstanceID>0</InstanceID></u:Stop>") }
    }

    private fun setTransportUri(device: DlnaDevice, mediaUrl: String, didl: String) {
        val action = """
            <u:SetAVTransportURI xmlns:u="$AV_TRANSPORT">
              <InstanceID>0</InstanceID>
              <CurrentURI>${xmlEscape(mediaUrl)}</CurrentURI>
              <CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>
            </u:SetAVTransportURI>
        """.trimIndent()
        sendSoap(device, "SetAVTransportURI", action)
    }

    private fun play(device: DlnaDevice) {
        val action = """
            <u:Play xmlns:u="$AV_TRANSPORT">
              <InstanceID>0</InstanceID>
              <Speed>1</Speed>
            </u:Play>
        """.trimIndent()
        sendSoap(device, "Play", action)
    }

    private fun sendSoap(device: DlnaDevice, action: String, bodyAction: String) {
        val envelope = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                $bodyAction
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val request = Request.Builder()
            .url(device.controlUrl)
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("SOAPACTION", "\"$AV_TRANSPORT#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                val errorCode = Regex("<errorCode>(.*?)</errorCode>", RegexOption.DOT_MATCHES_ALL)
                    .find(text)?.groupValues?.get(1)?.trim()
                throw IOException(
                    if (errorCode != null) "UPnP $errorCode" else "HTTP ${response.code}",
                )
            }
        }
    }

    private fun buildDidl(mediaUrl: String, title: String, artist: String): String {
        return """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="1" parentID="0" restricted="1">
                <dc:title>${xmlEscape(title)}</dc:title>
                <dc:creator>${xmlEscape(artist)}</dc:creator>
                <upnp:class>object.item.audioItem.musicTrack</upnp:class>
                <res protocolInfo="http-get:*:audio/mpeg:*">${xmlEscape(mediaUrl)}</res>
              </item>
            </DIDL-Lite>
        """.trimIndent()
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
