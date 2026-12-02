package com.simpletv.iptv

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

object NetworkClient {
    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    @Volatile
    private var cachedImageLoader: ImageLoader? = null

    fun imageLoader(context: Context): ImageLoader {
        cachedImageLoader?.let { return it }
        return synchronized(this) {
            cachedImageLoader?.let { return@synchronized it }
            val appCtx = context.applicationContext
            ImageLoader.Builder(appCtx)
                .okHttpClient(okHttp)
                .crossfade(false)
                .respectCacheHeaders(false)
                .memoryCache {
                    MemoryCache.Builder(appCtx)
                        .maxSizePercent(0.20)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(appCtx.cacheDir, "logo_cache"))
                        .maxSizeBytes(32L * 1024 * 1024)
                        .build()
                }
                .build()
                .also { cachedImageLoader = it }
        }
    }
}
