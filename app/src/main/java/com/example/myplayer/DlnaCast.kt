package com.example.myplayer

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors

// DLNA 投屏：SSDP 发现 MediaRenderer，本地 HTTP 服务推流（Range），
// AVTransport SOAP 遥控。电视自己解码，手机可息屏；格式兼容取决于电视
// （mkv/HEVC 10bit/ASS 字幕等常见不支持，界面有提示）。

data class DlnaDevice(
    val name: String,
    val descriptionUrl: String,
    val avTransportControlUrl: String,
)

object DlnaDiscovery {
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900

    /** 搜索约 [timeoutMs] 毫秒，逐个回调发现的设备（按 controlURL 去重）。 */
    suspend fun search(context: Context, timeoutMs: Long = 4000, onDevice: (DlnaDevice) -> Unit) {
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("myplayer-dlna")?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }
            val seen = mutableSetOf<String>()
            try {
                MulticastSocket().use { socket ->
                    socket.soTimeout = 600
                    val targets = listOf(
                        "urn:schemas-upnp-org:device:MediaRenderer:1",
                        "urn:schemas-upnp-org:service:AVTransport:1",
                    )
                    for (st in targets) {
                        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_ADDR:$SSDP_PORT\r\n" +
                            "MAN: \"ssdp:discover\"\r\nMX: 3\r\nST: $st\r\n\r\n"
                        val bytes = msg.toByteArray(Charsets.UTF_8)
                        runCatching {
                            socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(SSDP_ADDR), SSDP_PORT))
                        }
                    }
                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                        } catch (e: Exception) {
                            continue // 超时继续等到 deadline
                        }
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val location = text.lineSequence()
                            .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim() ?: continue
                        if (!seen.add(location)) continue
                        val device = runCatching { fetchDescription(location) }.getOrNull() ?: continue
                        withContext(Dispatchers.Main) { onDevice(device) }
                    }
                }
            } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
            }
        }
    }

    private fun fetchDescription(location: String): DlnaDevice? {
        val conn = (URL(location).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
        }
        val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        conn.disconnect()
        var friendlyName = ""
        var controlUrl = ""
        var inAvTransport = false
        var currentTag = ""
        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> currentTag = parser.name ?: ""
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    when (currentTag) {
                        "friendlyName" -> if (friendlyName.isEmpty()) friendlyName = text
                        "serviceType" -> inAvTransport = text.contains("AVTransport")
                        "controlURL" -> if (inAvTransport && controlUrl.isEmpty()) controlUrl = text
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "service") inAvTransport = false
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        if (controlUrl.isEmpty()) return null
        val resolved = URL(URL(location), controlUrl).toString()
        return DlnaDevice(
            name = friendlyName.ifBlank { URL(location).host },
            descriptionUrl = location,
            avTransportControlUrl = resolved,
        )
    }

    /** 本机局域网 IPv4（电视回连 HTTP 服务用）。 */
    fun localIpv4(): String? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}

/** 把当前媒体以 HTTP + Range 暴露给电视；文件优先走 RandomAccessFile，
 *  content:// 走 ContentResolver 流（skip 到 Range 起点）。 */
class DlnaMediaServer(
    private val context: Context,
    private val mediaUri: String,
    private val realPath: String,
    private val mime: String,
    private val subtitleFile: File?,
) {
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false
    var port: Int = 0
        private set

    fun start(): Boolean {
        return runCatching {
            serverSocket = ServerSocket(0)
            port = serverSocket!!.localPort
            running = true
            pool.execute {
                while (running) {
                    val client = runCatching { serverSocket?.accept() }.getOrNull() ?: break
                    pool.execute { runCatching { handle(client) }; runCatching { client.close() } }
                }
            }
            true
        }.getOrDefault(false)
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        pool.shutdownNow()
    }

    private fun mediaLength(): Long {
        val f = File(realPath)
        if (f.isFile) return f.length()
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(android.net.Uri.parse(mediaUri), "r")?.use { it.length }
        }.getOrNull() ?: -1L
    }

    private fun openMediaAt(offset: Long): InputStream? {
        val f = File(realPath)
        if (f.isFile) {
            val raf = RandomAccessFile(f, "r")
            raf.seek(offset)
            return object : InputStream() {
                override fun read(): Int = raf.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
                override fun close() = raf.close()
            }
        }
        val stream = runCatching {
            context.contentResolver.openInputStream(android.net.Uri.parse(mediaUri))
        }.getOrNull() ?: return null
        var remaining = offset
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped <= 0) break
            remaining -= skipped
        }
        return stream
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 30_000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0]
        val path = parts[1].substringBefore('?')
        var rangeHeader: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) rangeHeader = line.substringAfter(':').trim()
        }
        val out = socket.getOutputStream()
        val isSubtitle = path.startsWith("/subtitle")
        val total = if (isSubtitle) (subtitleFile?.length() ?: -1L) else mediaLength()
        if (total < 0 || (isSubtitle && subtitleFile == null)) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        var start = 0L
        var end = total - 1
        var partial = false
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',')
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val s = spec.substring(0, dash).toLongOrNull()
                val e = spec.substring(dash + 1).toLongOrNull()
                if (s != null) start = s
                if (e != null) end = minOf(e, total - 1)
                if (s == null && e != null) { // suffix range
                    start = maxOf(0L, total - e)
                    end = total - 1
                }
                partial = true
            }
        }
        if (start > end || start >= total) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        val length = end - start + 1
        val contentType = if (isSubtitle) "text/srt" else mime.ifBlank { "video/mp4" }
        val header = buildString {
            append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $length\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (partial) append("Content-Range: bytes $start-$end/$total\r\n")
            append("transferMode.dlna.org: Streaming\r\n")
            append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        if (method.equals("HEAD", ignoreCase = true)) {
            out.flush()
            return
        }
        val stream = if (isSubtitle) {
            val raf = RandomAccessFile(subtitleFile!!, "r")
            raf.seek(start)
            object : InputStream() {
                override fun read(): Int = raf.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
                override fun close() = raf.close()
            }
        } else {
            openMediaAt(start)
        } ?: return
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
        }
        out.flush()
    }
}

object DlnaSoap {
    private const val SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun call(controlUrl: String, action: String, args: String): String? {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="$SERVICE"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPAction", "\"$SERVICE#$action\"")
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(Charsets.UTF_8)?.readText()
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    suspend fun setUriAndPlay(
        device: DlnaDevice,
        mediaUrl: String,
        title: String,
        mime: String,
        subtitleUrl: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val protocolInfo = "http-get:*:${mime.ifBlank { "video/mp4" }}:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val subtitleRes = if (subtitleUrl != null) {
            """<res protocolInfo="http-get:*:text/srt:*">${xmlEscape(subtitleUrl)}</res>""" +
                """<sec:CaptionInfoEx sec:type="srt" xmlns:sec="http://www.sec.co.kr/">${xmlEscape(subtitleUrl)}</sec:CaptionInfoEx>"""
        } else ""
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${xmlEscape(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo="${xmlEscape(protocolInfo)}">${xmlEscape(mediaUrl)}</res>$subtitleRes</item></DIDL-Lite>"""
        val setResult = call(
            device.avTransportControlUrl, "SetAVTransportURI",
            "<CurrentURI>${xmlEscape(mediaUrl)}</CurrentURI><CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
        ) ?: return@withContext false
        if (setResult.contains("Fault", ignoreCase = true)) return@withContext false
        val playResult = call(device.avTransportControlUrl, "Play", "<Speed>1</Speed>")
        playResult != null && !playResult.contains("Fault", ignoreCase = true)
    }

    suspend fun play(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        call(device.avTransportControlUrl, "Play", "<Speed>1</Speed>") != null
    }

    suspend fun pause(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        call(device.avTransportControlUrl, "Pause", "") != null
    }

    suspend fun stop(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        call(device.avTransportControlUrl, "Stop", "") != null
    }

    suspend fun seek(device: DlnaDevice, seconds: Float): Boolean = withContext(Dispatchers.IO) {
        val target = formatDlnaTime(seconds)
        call(device.avTransportControlUrl, "Seek", "<Unit>REL_TIME</Unit><Target>$target</Target>") != null
    }

    /** 返回 (positionSec, durationSec)，失败为 null。 */
    suspend fun positionInfo(device: DlnaDevice): Pair<Float, Float>? = withContext(Dispatchers.IO) {
        val xml = call(device.avTransportControlUrl, "GetPositionInfo", "") ?: return@withContext null
        val rel = Regex("<RelTime>([^<]+)</RelTime>").find(xml)?.groupValues?.get(1)
        val dur = Regex("<TrackDuration>([^<]+)</TrackDuration>").find(xml)?.groupValues?.get(1)
        val pos = rel?.let { parseDlnaTime(it) } ?: return@withContext null
        pos to (dur?.let { parseDlnaTime(it) } ?: 0f)
    }

    fun formatDlnaTime(seconds: Float): String {
        val total = seconds.toInt().coerceAtLeast(0)
        return "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }

    fun parseDlnaTime(text: String): Float? {
        val parts = text.trim().split(':')
        if (parts.size != 3) return null
        val h = parts[0].toFloatOrNull() ?: return null
        val m = parts[1].toFloatOrNull() ?: return null
        val s = parts[2].toFloatOrNull() ?: return null
        return h * 3600 + m * 60 + s
    }
}

/** 同名外挂字幕（.srt 优先，电视对 ass 支持差，只推 srt）。 */
fun findSameNameSrt(realPath: String): File? {
    val media = File(realPath)
    if (!media.isFile) return null
    val base = media.name.substringBeforeLast('.', media.name)
    val srt = File(media.parentFile, "$base.srt")
    return if (srt.isFile) srt else null
}

fun dlnaMimeFor(pathOrName: String, fallback: String): String {
    val ext = pathOrName.substringAfterLast('.', "").lowercase().substringBefore('?')
    return when (ext) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "ts", "m2ts" -> "video/mp2t"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "aac", "m4a" -> "audio/mp4"
        else -> fallback.ifBlank { "video/mp4" }
    }
}

/** 电视大概率解不了的容器/编码提示（界面文案用）。 */
fun dlnaCompatRisky(pathOrName: String): Boolean {
    val ext = pathOrName.substringAfterLast('.', "").lowercase().substringBefore('?')
    return ext in setOf("mkv", "avi", "rmvb", "rm", "flv", "wmv", "webm")
}
