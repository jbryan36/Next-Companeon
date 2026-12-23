package com.next.companion

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

object LaunchStreamNext {
    private const val TAG = "LaunchStreamNext"
    private const val OVERLAY_CLASS = "com.streamnext.tv.ui.OverlayActivity"

    /**
     * Dispara Stream-Next usando el protocolo estándar stremio:///detail/...
     * (mismo contrato que usan Stremio y Nuvio).
     */
    fun open(
        context: Context,
        match: CompanionResolvedMatch,
        targetPackage: String = "com.amazon.amazonvideo.livingroom",
        season: Int = 1,
        episode: Int = 1
    ): Boolean {
        val cleanImdb = match.imdbId.orEmpty().trim().substringBefore(":")
        if (!cleanImdb.startsWith("tt", ignoreCase = true)) {
            Log.w(TAG, "Cancelado: match sin imdbId válido para \"${match.title}\"")
            return false
        }

        val isSeries = match.mediaType.equals("series", ignoreCase = true) ||
            match.mediaType.equals("tv", ignoreCase = true)

        val stremioUri = if (isSeries) {
            Uri.parse("stremio:///detail/series/$cleanImdb/$cleanImdb:$season:$episode")
        } else {
            Uri.parse("stremio:///detail/movie/$cleanImdb")
        }

        val intent = Intent(Intent.ACTION_VIEW, stremioUri).apply {
            component = ComponentName(targetPackage, OVERLAY_CLASS)
            // En LaunchStreamNext, junto al stremio://
            putExtra(Intent.EXTRA_TITLE, match.title)
            putExtra(PlayerActivity.EXTRA_STREAM_TITLE, currentTitle)
            putExtra("com.streamnext.tv.EXTRA_YEAR", match.year)
            putExtra("com.streamnext.tv.EXTRA_TMDB_ID", match.tmdbId)
            putExtra("com.streamnext.tv.EXTRA_MEDIA_TYPE", match.mediaType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        return runCatching {
            Log.d(TAG, "Abriendo Stream-Next -> $stremioUri (${match.title})")
            context.startActivity(intent)
            true
        }.onFailure { e ->
            Log.e(TAG, "Error lanzando Stream-Next: ${e.message}")
        }.getOrDefault(false)
    }
}
