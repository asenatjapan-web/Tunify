package com.example

import android.content.Context
import android.util.Log
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.google.firebase.FirebaseApp
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

object AppInitializer {
    private const val TAG = "AppInitializer"

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appContext = context.applicationContext
            Log.d(TAG, "Starting initialization sequence")

            try {
                val firebaseApps = FirebaseApp.getApps(appContext)
                if (firebaseApps.isEmpty()) {
                    FirebaseApp.initializeApp(appContext)
                    Log.d(TAG, "FirebaseApp initialized successfully")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize FirebaseApp", e)
            }

            configureFastCoilImageLoader(appContext)
            initialized = true
            Log.d(TAG, "Initialization sequence completed")
        }
    }

    private fun configureFastCoilImageLoader(context: Context) {
        try {
            val artworkOkHttp = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
                .followRedirects(true)
                .followSslRedirects(true)
                .build()

            val imageLoader = ImageLoader.Builder(context)
                .okHttpClient(artworkOkHttp)
                .memoryCache {
                    MemoryCache.Builder(context)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(context.cacheDir, "coil_artwork_cache"))
                        .maxSizeBytes(100L * 1024L * 1024L)
                        .build()
                }
                .respectCacheHeaders(false)
                .crossfade(100)
                .build()

            Coil.setImageLoader(imageLoader)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to configure custom Coil ImageLoader", e)
        }
    }
}
