package com.next.companion

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SearchRequestReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "CompanionSearch"
        const val ACTION_SEARCH_TITLE = "com.next.companion.ACTION_SEARCH_TITLE"
        private const val DEFAULT_PACKAGE = "com.amazon.amazonvideo.livingroom"
        private const val DEDUP_WINDOW_MS = 3_000L

        @Volatile
        private var lastDispatchedKey: String = ""

        @Volatile
        private var lastDispatchedAt: Long = 0L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val rawTitle = intent.getStringExtra("title")?.trim().orEmpty()
        val hintType = intent.getStringExtra("type")?.trim()?.lowercase()
        val yearHint = intent.getStringExtra("year")?.trim()
        val requestedPkg = intent.getStringExtra("target_pkg")?.trim().orEmpty()
        val targetPkg = CompanionAccessibilityService.PROVIDER_PACKAGES.keys
            .firstOrNull { requestedPkg.startsWith(it) }
            ?: DEFAULT_PACKAGE

        if (rawTitle.isBlank()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext
                val apiKey = CompanionTmdbKeyProvider.resolveKey(appContext)
                val resolver = CompanionTmdbResolver(CompanionMatchCache(appContext))
                val match = resolver.resolve(
                    apiKey = apiKey,
                    rawTitle = rawTitle,
                    hintType = hintType,
                    yearHint = yearHint
                )

                val imdb = match.imdbId?.trim().orEmpty()
                if (match.verified && imdb.startsWith("tt")) {
                    val mediaType = match.mediaType.ifBlank { hintType ?: "series" }
                    val detailId = if (mediaType == "series") "$imdb:1:1" else imdb
                    val stremioUri = Uri.parse("stremio:///detail/$mediaType/$imdb/$detailId")

                    val dispatchKey = "$targetPkg:$stremioUri"
                    val now = SystemClock.elapsedRealtime()
                    if (dispatchKey == lastDispatchedKey && (now - lastDispatchedAt) < DEDUP_WINDOW_MS) {
                        Log.d(TAG, "Broadcast duplicado ignorado para $dispatchKey")
                        return@launch
                    }
                    lastDispatchedKey = dispatchKey
                    lastDispatchedAt = now

                    Log.d(TAG, "Disparando Método 1 -> pkg=$targetPkg uri=$stremioUri title=${match.title}")
                    val launch = Intent(Intent.ACTION_VIEW, stremioUri).apply {
                        component = ComponentName(targetPkg, "com.streamnext.tv.ui.OverlayActivity")
                        putExtra(Intent.EXTRA_TITLE, match.title)
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    }
                    appContext.startActivity(launch)
                } else {
                    Log.w(TAG, "No se resolvió tt para petición: \"$rawTitle\"")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error en SearchRequestReceiver: ${e.message}", e)
            } finally {
                pending.finish()
            }
        }
    }
}
