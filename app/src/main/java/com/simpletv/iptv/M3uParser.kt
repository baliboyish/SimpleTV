package com.simpletv.iptv

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    val logoUrl: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val playlistName: String = "Default"
)

object M3uParser {
    const val PLAYLIST_MARKER_PREFIX = "#SIMPLETV-PLAYLIST:"

    private val groupRegex = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val idRegex = Regex("""tvg-id="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE)

    private fun findExtInfCommaIndex(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return i
            }
        }
        return line.indexOf(',')
    }

    fun parse(content: String, defaultPlaylistName: String = "Default"): List<Channel> {
        val channels = mutableListOf<Channel>()
        var currentPlaylist = defaultPlaylistName
        var currentName = ""
        var currentGroup = "Lainnya"
        var currentId = ""
        var currentLogo = ""
        var currentUa = ""
        var currentRef = ""
        var hasExtInf = false

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith(PLAYLIST_MARKER_PREFIX, ignoreCase = true) -> {
                    val markerName = line.substringAfter(":").trim()
                    if (markerName.isNotEmpty()) {
                        currentPlaylist = markerName
                    }
                    hasExtInf = false
                }
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val comma = findExtInfCommaIndex(line)
                    currentName = if (comma >= 0) line.substring(comma + 1).trim() else "Channel"
                    val attrs = if (comma >= 0) line.substring(0, comma) else line
                    currentGroup = groupRegex.find(attrs)?.groupValues?.get(1)?.ifBlank { "Lainnya" } ?: "Lainnya"
                    currentId = idRegex.find(attrs)?.groupValues?.get(1) ?: currentName
                    val rawLogo = logoRegex.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
                    currentLogo = if (
                        rawLogo.startsWith("http://", ignoreCase = true) ||
                        rawLogo.startsWith("https://", ignoreCase = true)
                    ) {
                        rawLogo
                    } else {
                        ""
                    }
                    currentUa = ""
                    currentRef = ""
                    hasExtInf = true
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) && hasExtInf -> {
                    val opt = line.substringAfter("#EXTVLCOPT:")
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            currentUa = opt.substringAfter("=").trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ||
                            opt.startsWith("http-referer=", ignoreCase = true) ->
                            currentRef = opt.substringAfter("=").trim()
                    }
                }
                !line.startsWith("#") && hasExtInf -> {
                    if (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true)) {
                        channels.add(
                            Channel(
                                id = "${currentId}_${channels.size}",
                                name = currentName,
                                group = currentGroup,
                                url = line,
                                logoUrl = currentLogo,
                                userAgent = currentUa,
                                referer = currentRef,
                                playlistName = currentPlaylist
                            )
                        )
                    }
                    hasExtInf = false
                }
            }
        }
        return channels
    }
}
