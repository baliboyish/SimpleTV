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
    private val getCustomPlaylists: () -> List<CustomPlaylist> = { emptyList() },
    private val onPlaylistAdded: (name: String, url: String) -> Unit,
    private val onPlaylistDeleted: (url: String) -> Unit = {}
) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferred = mutableListOf<String>()
            val fallback = mutableListOf<String>()
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback || intf.isVirtual) continue
                val ifName = intf.name.lowercase()
                if (ifName.startsWith("tun") ||
                    ifName.startsWith("tap") ||
                    ifName.startsWith("ppp") ||
                    ifName.startsWith("rmnet") ||
                    ifName.startsWith("docker") ||
                    ifName.startsWith("dummy")
                ) {
                    continue
                }
                for (addr in intf.inetAddresses) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress ?: continue
                        if ((ifName.startsWith("wlan") || ifName.startsWith("eth")) && addr.isSiteLocalAddress) {
                            preferred.add(host)
                        } else {
                            fallback.add(host)
                        }
                    }
                }
            }
            return preferred.firstOrNull() ?: fallback.firstOrNull() ?: "192.168.1.5"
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
                        runCatching {
                            client.use { sock ->
                                sock.soTimeout = 5000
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
                                var isError = false
                                if (requestLine.startsWith("POST ")) {
                                    if (contentLength in 1..65536) {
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
                                                val k = runCatching { URLDecoder.decode(part.substring(0, eq), "UTF-8") }.getOrDefault("")
                                                val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault("")
                                                if (k.isNotEmpty()) k to v else null
                                            } else null
                                        }.toMap()

                                        val action = params["action"]?.trim().orEmpty()
                                        val url = params["url"]?.trim().orEmpty()
                                        if (action == "delete") {
                                            if (url.isNotBlank()) {
                                                onPlaylistDeleted(url)
                                                statusMsg = "Playlist berhasil dihapus. Daftar di TV sedang diperbarui."
                                            }
                                        } else {
                                            val name = params["name"]?.trim().orEmpty().ifBlank { "Playlist Saya" }
                                            if (url.startsWith("http://") || url.startsWith("https://")) {
                                                onPlaylistAdded(name, url)
                                                statusMsg = "Terkirim! Playlist '$name' sedang dimuat di TV."
                                            } else {
                                                statusMsg = "URL tidak valid. Pastikan diawali http:// atau https://"
                                                isError = true
                                            }
                                        }
                                    } else if (contentLength != 0) {
                                        statusMsg = "Permintaan terlalu besar atau tidak valid."
                                        isError = true
                                    }
                                }

                                val html = buildHtml(statusMsg, isError, getCustomPlaylists())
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

    private fun escapeHtml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun buildHtml(statusMsg: String, isError: Boolean, playlists: List<CustomPlaylist>): String {
        val listHtml = if (playlists.isEmpty()) {
            "<p class='empty'>Belum ada playlist tambahan. Tambahkan link M3U di atas.</p>"
        } else {
            playlists.joinToString("") { pl ->
                val safeName = escapeHtml(pl.name)
                val safeUrl = escapeHtml(pl.url)
                """
                <div class='pl-item'>
                  <div class='pl-meta'>
                    <div class='pl-name'>$safeName</div>
                    <div class='pl-url'>$safeUrl</div>
                  </div>
                  <form method='POST' action='/' style='margin:0;'>
                    <input type='hidden' name='action' value='delete'/>
                    <input type='hidden' name='url' value='$safeUrl'/>
                    <button type='submit' class='del-btn'>Hapus</button>
                  </form>
                </div>
                """.trimIndent()
            }
        }

        val statusBlock = if (statusMsg.isNotBlank()) {
            val cls = if (isError) "msg msg-err" else "msg msg-ok"
            "<div class='$cls'>${escapeHtml(statusMsg)}</div>"
        } else ""

        return """
        <!DOCTYPE html>
        <html lang="id">
        <head>
          <meta charset="UTF-8"/>
          <meta name="viewport" content="width=device-width,initial-scale=1"/>
          <title>ShellaTV — Kirim Playlist</title>
          <style>
            body{margin:0;font-family:system-ui,sans-serif;background:#120f0d;color:#faf5ec;padding:24px 16px;}
            .card{max-width:480px;margin:0 auto;background:#1d1611;border:1px solid #44362b;border-radius:14px;padding:22px;}
            h2{margin:0 0 6px;font-size:20px;}
            h3{margin:20px 0 10px;font-size:15px;color:#fcd34d;}
            p{margin:0 0 18px;color:#c4b5a3;font-size:13px;}
            label{display:block;font-size:13px;font-weight:600;margin-bottom:6px;color:#e7dac8;}
            input[type=text],input[name=name],input[name=url]{width:100%;box-sizing:border-box;padding:11px;border-radius:8px;border:1px solid #4a3b2f;background:#120f0d;color:#fff;font-size:14px;margin-bottom:14px;}
            button[type=submit]{width:100%;padding:12px;border:none;border-radius:8px;background:#f59e0b;color:#120f0d;font-weight:800;font-size:15px;cursor:pointer;}
            .msg{margin-top:14px;padding:10px;border-radius:8px;background:#291e16;border:1px solid #b45309;color:#fde68a;font-size:13px;}
            .msg-err{background:#2b1414;border-color:#b91c1c;color:#fecaca;}
            .pl-item{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:10px;border-radius:8px;background:#14100d;border:1px solid #33271e;margin-bottom:8px;}
            .pl-meta{min-width:0;flex:1;}
            .pl-name{font-size:14px;font-weight:700;color:#faf5ec;}
            .pl-url{font-size:11px;color:#c4b5a3;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
            .del-btn{width:auto !important;padding:7px 12px !important;background:#7f1d1d !important;color:#fecaca !important;font-size:12px !important;}
            .empty{font-size:12px;color:#9c8c79;margin:0;}
          </style>
        </head>
        <body>
          <div class="card">
            <h2>ShellaTV — Import Playlist</h2>
            <p>Kirim link M3U / M3U8 dari HP langsung ke TV.</p>
            <form method="POST" action="/">
              <label>Nama Playlist</label>
              <input name="name" placeholder="Contoh: Film / Sport / Keluarga" />
              <label>URL Playlist (.m3u / .m3u8)</label>
              <input name="url" placeholder="https://..." required />
              <button type="submit">Kirim ke TV</button>
            </form>
            $statusBlock
            <h3>Playlist Tambahan Tersimpan</h3>
            $listHtml
          </div>
        </body>
        </html>
        """.trimIndent()
    }
}
