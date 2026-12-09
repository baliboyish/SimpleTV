package com.simpletv.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

data class CustomPlaylist(val name: String, val url: String)

object PlaylistRepository {
    private val DEFAULT_SOURCES = listOf(
        CustomPlaylist("Nasional TV", "https://raw.githubusercontent.com/baliboyish/iptv-news/main/nasional.m3u"),
        CustomPlaylist("Main IPTV", "https://raw.githubusercontent.com/baliboyish/iptv-news/main/main.m3u")
    )

    private const val PREFS_NAME = "simpletv_cache"
    private const val KEY_M3U_CACHE = "cached_m3u_combined_v3"
    private const val KEY_CUSTOM_PLAYLISTS = "custom_playlists_v1"
    private const val CACHE_FILE_NAME = "m3u_combined_v5.m3u"
    private const val CACHE_TTL_MS = 12L * 60 * 60 * 1000

    private val client = NetworkClient.okHttp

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

    fun getAllSources(context: Context): List<CustomPlaylist> =
        DEFAULT_SOURCES + getCustomPlaylists(context)

    fun addCustomPlaylist(context: Context, name: String, url: String) {
        val current = getCustomPlaylists(context).toMutableList()
        if (current.none { it.url == url }) {
            current.add(CustomPlaylist(name.replace("|", " ").trim().ifBlank { "Playlist Saya" }, url))
            val serialized = current.joinToString("\n") { "${it.name}|${it.url}" }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CUSTOM_PLAYLISTS, serialized)
                .apply()
        }
    }

    fun removeCustomPlaylist(context: Context, url: String) {
        val current = getCustomPlaylists(context).filter { it.url != url }
        val serialized = current.joinToString("\n") { "${it.name}|${it.url}" }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_PLAYLISTS, serialized)
            .apply()
    }

    suspend fun loadChannels(context: Context, forceRefresh: Boolean = false): List<Channel> =
        withContext(Dispatchers.IO) {
            val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)
            val isCacheFresh = cacheFile.exists() &&
                (System.currentTimeMillis() - cacheFile.lastModified()) < CACHE_TTL_MS

            if (!forceRefresh && isCacheFresh) {
                val cached = runCatching { cacheFile.readText() }.getOrNull()
                if (!cached.isNullOrBlank()) {
                    val parsed = M3uParser.parse(cached)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            }

            val allSources = getAllSources(context)
            val combined = StringBuilder()
            for (source in allSources) {
                try {
                    val req = Request.Builder().url(source.url).build()
                    client.newCall(req).execute().use { res ->
                        if (res.isSuccessful) {
                            res.body?.string()?.let { body ->
                                combined
                                    .append(M3uParser.PLAYLIST_MARKER_PREFIX)
                                    .append(source.name)
                                    .append("\n")
                                    .append(body)
                                    .append("\n")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            val resultText = combined.toString()
            if (resultText.isNotBlank()) {
                val parsed = M3uParser.parse(resultText)
                if (parsed.isNotEmpty()) {
                    runCatching {
                        val tmp = File(context.cacheDir, "$CACHE_FILE_NAME.tmp")
                        tmp.writeText(resultText)
                        if (!tmp.renameTo(cacheFile)) {
                            cacheFile.writeText(resultText)
                            tmp.delete()
                        }
                    }
                    return@withContext parsed
                }
            }

            if (cacheFile.exists()) {
                val stale = runCatching { cacheFile.readText() }.getOrNull()
                if (!stale.isNullOrBlank()) {
                    val parsed = M3uParser.parse(stale)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            }

            val legacyFallback = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_M3U_CACHE, "") ?: ""
            M3uParser.parse(legacyFallback, defaultPlaylistName = "Nasional TV")
        }
}
