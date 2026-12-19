package com.next.companion

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SearchRequestReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "CompanionSearch"
        const val ACTION_SEARCH_TITLE = "com.next.companion.ACTION_SEARCH_TITLE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val rawTitle = intent.getStringExtra("title")?.trim().orEmpty()
        val hintType = intent.getStringExtra("type")?.trim()?.lowercase()
        val yearHint = intent.getStringExtra("year")?.trim()
        val targetPkg = intent.getStringExtra("target_pkg")
            ?.takeIf { it.isNotBlank() }
            ?: "com.amazon.amazonvideo.livingroom"

        if (rawTitle.isBlank()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Si guardas TMDB API key en prefs/BuildConfig, pásala aquí; si no, "" usa Cinemeta
                val apiKey = ""
                val resolver = CompanionTmdbResolver(CompanionMatchCache(context.applicationContext))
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

                    Log.d(TAG, "Disparando Método 1 -> uri=$stremioUri title=${match.title}")
                    val launch = Intent(Intent.ACTION_VIEW, stremioUri).apply {
                        component = ComponentName(targetPkg, "com.streamnext.tv.ui.OverlayActivity")
                        putExtra(Intent.EXTRA_TITLE, match.title)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(launch)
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
