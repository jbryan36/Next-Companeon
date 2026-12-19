package com.next.companion

import android.content.Context
import android.net.Uri

object CompanionTmdbKeyProvider {
    private const val PREFS_NAME = "next_companion_prefs"
    private const val KEY_OVERRIDE_TMDB = "tmdb_api_key_override"

    // Ajusta authority/columna si tu YT-WatchNext usa otro nombre en su provider
    private const val WATCHNEXT_CONFIG_URI = "content://com.yt.watchnext.config/settings"

    @Volatile
    private var cachedRemoteKey: String? = null
    @Volatile
    private var cachedRemoteAtMs: Long = 0L

    fun resolveKey(context: Context): String {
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

        val cursor = context.contentResolver.query(uri, null, null, null, null)
            android.util.Log.d("CompanionKey", "cursor=${cursor != null}")

        return try {
            val uri = Uri.parse(WATCHNEXT_CONFIG_URI)
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return ""
                val idx = cursor.getColumnIndex("tmdb_api_key")
                    .takeIf { it >= 0 }
                    ?: cursor.getColumnIndex("tmdbKey")
                val key = if (idx >= 0) cursor.getString(idx)?.trim().orEmpty() else ""
                cachedRemoteKey = key
                cachedRemoteAtMs = now
                key
            }.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
