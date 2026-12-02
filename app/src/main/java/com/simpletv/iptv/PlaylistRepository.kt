package com.simpletv.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class CustomPlaylist(val name: String, val url: String)

object PlaylistRepository {
    private val DEFAULT_URLS = listOf(
        "https://raw.githubusercontent.com/baliboyish/iptv-news/main/nasional.m3u",
        "https://raw.githubusercontent.com/baliboyish/iptv-news/main/main.m3u"
    )

    private const val PREFS_NAME = "simpletv_cache"
    private const val KEY_M3U_CACHE = "cached_m3u_combined_v2"
    private const val KEY_CUSTOM_PLAYLISTS = "custom_playlists_v1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun getCustomPlaylists(context: Context): List<CustomPlaylist> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PLAYLISTS, "") ?: ""
        return raw.lineSequence()
            .filter { it.contains("|") }
            .map {
                val idx = it.indexOf('|')
                CustomPlaylist(it.substring(0, idx), it.substring(idx + 1))
            }
            .toList()
    }

    fun addCustomPlaylist(context: Context, name: String, url: String) {
        val current = getCustomPlaylists(context).toMutableList()
        if (current.none { it.url == url }) {
            current.add(CustomPlaylist(name.replace("|", " "), url))
            val serialized = current.joinToString("\n") { "${it.name}|${it.url}" }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CUSTOM_PLAYLISTS, serialized)
                .apply()
        }
    }

    suspend fun loadChannels(context: Context, forceRefresh: Boolean = false): List<Channel> =
        withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!forceRefresh) {
                val cached = prefs.getString(KEY_M3U_CACHE, null)
                if (!cached.isNullOrBlank()) {
                    val parsed = M3uParser.parse(cached)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            }

            val allUrls = DEFAULT_URLS + getCustomPlaylists(context).map { it.url }
            val combined = StringBuilder()
            for (url in allUrls) {
                try {
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { res ->
                        if (res.isSuccessful) {
                            res.body?.string()?.let { body ->
                                combined.append(body).append("\n")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            val resultText = combined.toString()
            if (resultText.isNotBlank()) {
                prefs.edit().putString(KEY_M3U_CACHE, resultText).apply()
                return@withContext M3uParser.parse(resultText)
            }

            val fallback = prefs.getString(KEY_M3U_CACHE, "") ?: ""
            M3uParser.parse(fallback)
        }
}
