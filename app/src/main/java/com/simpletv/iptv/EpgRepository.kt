package com.simpletv.iptv

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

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

    private val client = NetworkClient.okHttp

    private val wibFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        }
    }

    private fun formatWibRange(startMs: Long, stopMs: Long): String {
        val fmt = wibFormat.get()!!
        return "${fmt.format(Date(startMs))} – ${fmt.format(Date(stopMs))} WIB"
    }

    private val xmlDateFormats = listOf(
        SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US),
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    )

    private fun parseXmltvTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        for (fmt in xmlDateFormats) {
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
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var xml = if (!forceRefresh) prefs.getString(KEY_XML, null) else null

            if (xml.isNullOrBlank()) {
                try {
                    val req = Request.Builder().url(DEFAULT_EPG_URL).build()
                    client.newCall(req).execute().use { res ->
                        if (res.isSuccessful) {
                            xml = res.body?.string()
                            if (!xml.isNullOrBlank()) {
                                prefs.edit().putString(KEY_XML, xml).apply()
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            if (xml.isNullOrBlank()) {
                xml = prefs.getString(KEY_XML, "") ?: ""
            }
            if (xml.isNullOrBlank()) return@withContext emptyMap()

            parseXml(xml!!)
        }

    private fun parseXml(xml: String): Map<String, List<EpgProgram>> {
        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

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
