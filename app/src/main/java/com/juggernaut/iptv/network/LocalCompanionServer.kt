package com.juggernaut.iptv.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.wifi.WifiManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.juggernaut.iptv.model.PortalConfig
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.URLDecoder
import kotlin.concurrent.thread

class LocalCompanionServer(
    private val port: Int = 8899,
    private val onCredentialsReceived: (PortalConfig) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        thread(isDaemon = true) {
            try {
                serverSocket = ServerSocket(port)
                while (running) {
                    val socket = serverSocket?.accept() ?: break
                    thread(isDaemon = true) {
                        socket.use { client ->
                            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                            val requestLine = reader.readLine() ?: return@use
                            var contentLength = 0
                            var line: String?
                            while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                                if (line!!.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = line!!.substringAfter(":").trim().toIntOrNull() ?: 0
                                }
                            }

                            val out = client.getOutputStream()
                            if (requestLine.startsWith("POST /save")) {
                                val bodyChars = CharArray(contentLength)
                                reader.read(bodyChars, 0, contentLength)
                                val params = parseForm(String(bodyChars))
                                val config = PortalConfig(
                                    mode = params["mode"] ?: "XTREAM",
                                    serverUrl = params["server"] ?: "",
                                    username = params["user"] ?: "",
                                    password = params["pass"] ?: "",
                                    m3uUrl = params["m3u"] ?: "",
                                    epgUrl = params["epg"] ?: ""
                                )
                                onCredentialsReceived(config)

                                val successHtml = """
                                    <html><body style="background:#090B10;color:#00E5FF;font-family:sans-serif;text-align:center;padding:40px;">
                                    <h1>JUGGERNAUT</h1><p style="color:#fff;">Credentials sent to your TV!</p>
                                    </body></html>
                                """.trimIndent()
                                writeHttpResponse(out, successHtml)
                            } else {
                                writeHttpResponse(out, companionWebPage())
                            }
                        }
                    }
                }
            } catch (_: Exception) { }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
    }

    private fun parseForm(body: String): Map<String, String> {
        return body.split("&").mapNotNull { pair ->
            val parts = pair.split("=", limit = 2)
            if (parts.size == 2) {
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
            } else null
        }.toMap()
    }

    private fun writeHttpResponse(out: java.io.OutputStream, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun companionWebPage(): String = """
        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>
        body{background:#090B10;color:#fff;font-family:sans-serif;padding:20px;max-width:460px;margin:auto}
        h1{color:#00E5FF;letter-spacing:3px;text-align:center}
        input,select,button{width:100%;padding:12px;margin:8px 0;border-radius:8px;border:1px solid #00E5FF44;background:#141923;color:#fff;font-size:16px}
        button{background:#00E5FF;color:#090B10;font-weight:bold;border:none;margin-top:16px}
        </style></head><body>
        <h1>JUGGERNAUT</h1>
        <form method="POST" action="/save">
        <label>Login Type</label>
        <select name="mode"><option value="XTREAM">Xtream Codes API</option><option value="M3U">M3U Playlist URL</option></select>
        <input name="server" placeholder="Server URL (http://domain.com:8080)">
        <input name="user" placeholder="Username">
        <input name="pass" type="password" placeholder="Password">
        <input name="m3u" placeholder="M3U URL (if using M3U mode)">
        <input name="epg" placeholder="Optional XMLTV EPG URL">
        <button type="submit">SEND TO TV</button>
        </form></body></html>
    """.trimIndent()

    companion object {
        fun getLocalIpUrl(context: Context, port: Int = 8899): String {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val ip = wm.connectionInfo.ipAddress
            val formatted = String.format("%d.%d.%d.%d", ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff)
            return "http://$formatted:$port"
        }

        fun generateQrBitmap(text: String, size: Int = 400): Bitmap {
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            for (x in 0 until size) {
                for (y in 0 until size) {
                    bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            return bmp
        }
    }
}
