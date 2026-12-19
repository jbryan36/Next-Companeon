package com.next.companion

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

object LaunchStreamNext {
    private const val TAG = "LaunchProbe"
    private const val OVERLAY_CLASS = "com.streamnext.tv.ui.OverlayActivity"

    fun smart(
        context: Context,
        match: CompanionResolvedMatch,
        targetPackage: String = "com.amazon.amazonvideo.livingroom",
        season: Int = 1,
        episode: Int = 1
    ): Boolean {
        val cleanImdb = match.imdbId.orEmpty().trim().substringBefore(":")
        val cleanTmdb = match.tmdbId.orEmpty().trim().substringBefore(":")
        val mediaType = match.mediaType.orEmpty().ifBlank { "series" }

        // 1) Principal: extras explícitos
        if (cleanImdb.startsWith("tt", ignoreCase = true) || cleanTmdb.isNotBlank()) {
            if (viaExplicitExtras(context, targetPackage, match.title, mediaType, cleanImdb, cleanTmdb, season, episode)) {
                return true
            }
        }

        // 2) Secundario: caché de Companion por título
        if (match.title.isNotBlank()) {
            if (viaCompanionCache(context, targetPackage, match.title)) {
                return true
            }
        }

        // 3) Comodín de seguridad: stremio:///
        if (cleanImdb.startsWith("tt", ignoreCase = true)) {
            return viaStremioUri(context, targetPackage, match.title, mediaType, cleanImdb, season, episode)
        }
        return false
    }

    fun viaStremioUri(
        context: Context,
        targetPackage: String = "com.amazon.amazonvideo.livingroom",
        title: String,
        mediaType: String,
        imdbId: String,
        season: Int = 1,
        episode: Int = 1
    ): Boolean {
        val cleanImdb = imdbId.trim().substringBefore(":")
        val isSeries = mediaType.equals("series", true) || mediaType.equals("tv", true)
        val uri = if (isSeries) {
            Uri.parse("stremio:///detail/series/$cleanImdb/$cleanImdb:$season:$episode")
        } else {
            Uri.parse("stremio:///detail/movie/$cleanImdb")
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            component = ComponentName(targetPackage, OVERLAY_CLASS)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("launch_mode", "MODE_A_STREMIO_URI")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        Log.d(TAG, "Disparando MODE_A_STREMIO_URI -> $uri")
        return startSafely(context, intent, "MODE_A_STREMIO_URI")
    }

    fun viaExplicitExtras(
        context: Context,
        targetPackage: String = "com.amazon.amazonvideo.livingroom",
        title: String,
        mediaType: String,
        imdbId: String,
        tmdbId: String = "",
        season: Int = 1,
        episode: Int = 1
    ): Boolean {
        val intent = Intent("com.streamnext.tv.ACTION_OPEN").apply {
            component = ComponentName(targetPackage, OVERLAY_CLASS)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("media_type", mediaType)
            putExtra("imdb_id", imdbId)
            putExtra("tmdb_id", tmdbId)
            putExtra("season", season)
            putExtra("episode", episode)
            putExtra("launch_mode", "MODE_B_EXPLICIT_EXTRAS")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        Log.d(TAG, "Disparando MODE_B_EXPLICIT_EXTRAS -> title=$title imdb=$imdbId")
        return startSafely(context, intent, "MODE_B_EXPLICIT_EXTRAS")
    }

    fun viaCompanionCache(
        context: Context,
        targetPackage: String = "com.amazon.amazonvideo.livingroom",
        title: String
    ): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(targetPackage, OVERLAY_CLASS)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("launch_mode", "MODE_C_COMPANION_CACHE")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        Log.d(TAG, "Disparando MODE_C_COMPANION_CACHE -> title=$title")
        return startSafely(context, intent, "MODE_C_COMPANION_CACHE")
    }

    fun viaNativeDeepLink(
        context: Context,
        deepLinkUrl: String,
        targetPackage: String = "com.amazon.amazonvideo.livingroom"
    ): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLinkUrl)).apply {
            setPackage(targetPackage)
            putExtra("launch_mode", "MODE_D_NATIVE_DEEPLINK")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        Log.d(TAG, "Disparando MODE_D_NATIVE_DEEPLINK -> $deepLinkUrl")
        return startSafely(context, intent, "MODE_D_NATIVE_DEEPLINK")
    }

    private fun startSafely(context: Context, intent: Intent, mode: String): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure { e ->
            Log.e(TAG, "Fallo en $mode: ${e.message}")
        }.getOrDefault(false)
    }
}

