package com.simpletv.iptv

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    val userAgent: String = "",
    val referer: String = ""
)

object M3uParser {
    private val groupRegex = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val idRegex = Regex("""tvg-id="([^"]*)"""", RegexOption.IGNORE_CASE)

    fun parse(content: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        var currentName = ""
        var currentGroup = "Lainnya"
        var currentId = ""
        var currentUa = ""
        var currentRef = ""
        var hasExtInf = false

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val comma = line.indexOf(',')
                    currentName = if (comma >= 0) line.substring(comma + 1).trim() else "Channel"
                    val attrs = if (comma >= 0) line.substring(0, comma) else line
                    currentGroup = groupRegex.find(attrs)?.groupValues?.get(1)?.ifBlank { "Lainnya" } ?: "Lainnya"
                    currentId = idRegex.find(attrs)?.groupValues?.get(1) ?: currentName
                    currentUa = ""
                    currentRef = ""
                    hasExtInf = true
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) && hasExtInf -> {
                    val opt = line.substringAfter("#EXTVLCOPT:")
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            currentUa = opt.substringAfter("=").trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ->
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
                                userAgent = currentUa,
                                referer = currentRef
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
