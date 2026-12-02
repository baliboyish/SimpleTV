package com.simpletv.iptv

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class EpgProgram(
    val channelId: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
    val cachedTimeRangeWib: String
) {
    fun timeRangeWib(): String = cachedTimeRangeWib

    fun isLive(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs in startMs..stopMs

    fun progress(nowMs: Long = System.currentTimeMillis()): Float {
        if (stopMs <= startMs) return 0f
        return ((nowMs - startMs).toFloat() / (stopMs - startMs).toFloat()).coerceIn(0f, 1f)
    }
}

object EpgRepository {
    private const val DEFAULT_EPG_URL = "https://raw.githubusercontent.com/baliboyish/iptv-news/main/epg.xml"
    private const val PREFS = "simpletv_epg_cache"
    private const val KEY_XML = "epg_xml_v2"
    private const val CACHE_FILE_NAME = "epg_cache_v3.xml"
    private const val CACHE_TTL_MS = 6L * 60 * 60 * 1000

    private val client = NetworkClient.okHttp

    private val wibFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        }
    }

    private val xmlDateFormats = ThreadLocal.withInitial {
        listOf(
            SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US),
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        )
    }

    private fun formatWibRange(startMs: Long, stopMs: Long): String {
        val fmt = wibFormat.get()!!
        return "${fmt.format(Date(startMs))} – ${fmt.format(Date(stopMs))} WIB"
    }

    private fun parseXmltvTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val formats = xmlDateFormats.get() ?: return 0L
        for (fmt in formats) {
            try {
                val d = fmt.parse(raw.trim())
                if (d != null) return d.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    suspend fun loadEpg(context: Context, forceRefresh: Boolean = false): Map<String, List<EpgProgram>> =
        withContext(Dispatchers.IO) {
            val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)
            val isCacheFresh = cacheFile.exists() &&
                cacheFile.length() > 0L &&
                (System.currentTimeMillis() - cacheFile.lastModified()) < CACHE_TTL_MS

            if (!forceRefresh && isCacheFresh) {
                val parsed = runCatching {
                    FileInputStream(cacheFile).use { parseXml(it) }
                }.getOrNull()
                if (!parsed.isNullOrEmpty()) return@withContext parsed
            }

            var downloadedOk = false
            try {
                val req = Request.Builder().url(DEFAULT_EPG_URL).build()
                client.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val bodyStream = res.body?.byteStream()
                        if (bodyStream != null) {
                            val tmp = File(context.cacheDir, "$CACHE_FILE_NAME.tmp")
                            tmp.outputStream().use { out ->
                                bodyStream.copyTo(out)
                            }
                            if (tmp.length() > 0L) {
                                if (!tmp.renameTo(cacheFile)) {
                                    tmp.copyTo(cacheFile, overwrite = true)
                                    tmp.delete()
                                }
                                downloadedOk = true
                            } else {
                                tmp.delete()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }

            if (downloadedOk || (cacheFile.exists() && cacheFile.length() > 0L)) {
                val parsed = runCatching {
                    FileInputStream(cacheFile).use { parseXml(it) }
                }.getOrNull()
                if (!parsed.isNullOrEmpty()) return@withContext parsed
            }

            val legacyXml = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_XML, "") ?: ""
            if (legacyXml.isBlank()) return@withContext emptyMap()

            parseXml(ByteArrayInputStream(legacyXml.toByteArray(Charsets.UTF_8)))
        }

    private fun parseXml(stream: InputStream): Map<String, List<EpgProgram>> {
        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(BufferedInputStream(stream), "UTF-8")

            var eventType = parser.eventType
            var curChannel = ""
            var curStart = 0L
            var curStop = 0L
            var curTitle = ""
            var inProgramme = false

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "programme" -> {
                                inProgramme = true
                                curChannel = parser.getAttributeValue(null, "channel") ?: ""
                                curStart = parseXmltvTime(parser.getAttributeValue(null, "start"))
                                curStop = parseXmltvTime(parser.getAttributeValue(null, "stop"))
                                curTitle = ""
                            }
                            "title" -> if (inProgramme) {
                                curTitle = parser.nextText().trim()
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "programme" && inProgramme) {
                            if (curChannel.isNotBlank() && curTitle.isNotBlank() && curStart > 0L) {
                                map.getOrPut(curChannel) { mutableListOf() }
                                    .add(EpgProgram(curChannel, curTitle, curStart, curStop, formatWibRange(curStart, curStop)))
                            }
                            inProgramme = false
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (_: Exception) {
        }
        map.values.forEach { list -> list.sortBy { it.startMs } }
        return map
    }
}
