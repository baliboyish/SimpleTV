package com.simpletv.iptv

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLDecoder
import kotlin.concurrent.thread

class PhoneImportServer(
    private val port: Int = 8787,
    private val onPlaylistAdded: (name: String, url: String) -> Unit
) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (intf in interfaces) {
                for (addr in intf.inetAddresses) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return addr.hostAddress ?: "192.168.1.5"
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "192.168.1.5"
    }

    fun start() {
        if (running) return
        running = true
        thread(isDaemon = true) {
            try {
                serverSocket = ServerSocket(port)
                while (running) {
                    val client = serverSocket?.accept() ?: break
                    thread(isDaemon = true) {
                        client.use { sock ->
                            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                            val requestLine = reader.readLine() ?: return@use
                            var contentLength = 0
                            var line = reader.readLine()
                            while (!line.isNullOrEmpty()) {
                                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                                }
                                line = reader.readLine()
                            }

                            var statusMsg = ""
                            if (requestLine.startsWith("POST ")) {
                                val bodyChars = CharArray(contentLength)
                                var read = 0
                                while (read < contentLength) {
                                    val r = reader.read(bodyChars, read, contentLength - read)
                                    if (r <= 0) break
                                    read += r
                                }
                                val body = String(bodyChars, 0, read)
                                val params = body.split("&").mapNotNull { part ->
                                    val eq = part.indexOf('=')
                                    if (eq > 0) {
                                        URLDecoder.decode(part.substring(0, eq), "UTF-8") to
                                            URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                                    } else null
                                }.toMap()

                                val name = params["name"]?.trim().orEmpty().ifBlank { "Playlist Saya" }
                                val url = params["url"]?.trim().orEmpty()
                                if (url.startsWith("http://") || url.startsWith("https://")) {
                                    onPlaylistAdded(name, url)
                                    statusMsg = "Berhasil dikirim! Playlist '$name' sedang dimuat di TV."
                                } else {
                                    statusMsg = "URL tidak valid. Pastikan diawali http:// atau https://"
                                }
                            }

                            val html = buildHtml(statusMsg)
                            val bytes = html.toByteArray(Charsets.UTF_8)
                            val out = sock.getOutputStream()
                            out.write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
                            )
                            out.write(bytes)
                            out.flush()
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun buildHtml(statusMsg: String): String = """
        <!DOCTYPE html>
        <html lang="id">
        <head>
          <meta charset="UTF-8"/>
          <meta name="viewport" content="width=device-width,initial-scale=1"/>
          <title>SimpleTV — Kirim Playlist</title>
          <style>
            body{margin:0;font-family:system-ui,sans-serif;background:#090d16;color:#f8fafc;padding:24px 16px;}
            .card{max-width:460px;margin:0 auto;background:#111827;border:1px solid #1e293b;border-radius:14px;padding:22px;}
            h2{margin:0 0 6px;font-size:20px;}
            p{margin:0 0 18px;color:#94a3b8;font-size:13px;}
            label{display:block;font-size:13px;font-weight:600;margin-bottom:6px;color:#cbd5e1;}
            input{width:100%;box-sizing:border-box;padding:11px;border-radius:8px;border:1px solid #334155;background:#0b1120;color:#fff;font-size:14px;margin-bottom:14px;}
            button{width:100%;padding:12px;border:none;border-radius:8px;background:#38bdf8;color:#090d16;font-weight:800;font-size:15px;cursor:pointer;}
            .msg{margin-top:14px;padding:10px;border-radius:8px;background:#0f172a;color:#38bdf8;font-size:13px;}
          </style>
        </head>
        <body>
          <div class="card">
            <h2>SimpleTV — Import Playlist</h2>
            <p>Kirim link M3U / M3U8 dari HP langsung ke TV.</p>
            <form method="POST" action="/">
              <label>Nama Playlist</label>
              <input name="name" placeholder="Contoh: Film / Sport / Keluarga" />
              <label>URL Playlist (.m3u / .m3u8)</label>
              <input name="url" placeholder="https://..." required />
              <button type="submit">Kirim ke TV</button>
            </form>
            ${if (statusMsg.isNotBlank()) "<div class='msg'>$statusMsg</div>" else ""}
          </div>
        </body>
        </html>
    """.trimIndent()
}
