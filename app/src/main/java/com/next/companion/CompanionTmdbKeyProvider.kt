package com.next.companion

import android.content.Context
import android.net.Uri
import android.util.Log

object CompanionTmdbKeyProvider {
    private const val TAG = "CompanionKey"
    private const val PREFS_NAME = "next_companion_prefs"
    private const val KEY_OVERRIDE_TMDB = "tmdb_api_key_override"

    // Proveedor real de YT WatchNext: columna tmdb_key
    private const val WATCHNEXT_CONFIG_URI = "content://com.ytwatchnext.tv.player/config"

    @Volatile
    private var cachedRemoteKey: String? = null
    @Volatile
    private var cachedRemoteAtMs: Long = 0L

    fun resolveKey(context: Context): String {
        val test = "893bbcd7b73426caa2d9167d5d35abab"
        if (test.length >= 10) return test
        val remote = readFromWatchNext(context)
        if (remote.length >= 10) return remote

        val local = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_OVERRIDE_TMDB, "")
            ?.trim()
            .orEmpty()
        return if (local.length >= 10) local else ""
    }

    private fun readFromWatchNext(context: Context): String {
        val now = System.currentTimeMillis()
        val cached = cachedRemoteKey
        if (cached != null && now - cachedRemoteAtMs < 60_000L) return cached

        return try {
            val uri = Uri.parse(WATCHNEXT_CONFIG_URI)
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            Log.d(TAG, "cursor=${cursor != null}")

            cursor?.use { c ->
                if (!c.moveToFirst()) {
                    Log.w(TAG, "cursor vacío")
                    return@use ""
                }
                val idx = c.getColumnIndex("tmdb_key")
                val key = if (idx >= 0) c.getString(idx)?.trim().orEmpty() else ""
                Log.d(TAG, "columna tmdb_key idx=$idx longitud=${key.length}")
                cachedRemoteKey = key
                cachedRemoteAtMs = now
                key
            }.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "fallo al leer YT WatchNext: ${e.message}")
            ""
        }
    }
}
