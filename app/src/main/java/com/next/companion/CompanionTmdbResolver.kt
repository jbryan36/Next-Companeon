package com.next.companion

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

class CompanionTmdbResolver(private val cache: CompanionMatchCache) {

    companion object {
        private const val TAG = "CompanionResolver"
    }

    suspend fun resolve(
        apiKey: String,
        rawTitle: String,
        hintType: String?,
        yearHint: String?
    ): CompanionResolvedMatch = withContext(Dispatchers.IO) {
        val cleanTitle = extractCleanTitle(rawTitle)
        if (cleanTitle.isBlank()) {
            return@withContext CompanionResolvedMatch(
                title = rawTitle.trim(),
                year = yearHint.orEmpty(),
                verified = false
            )
        }

        cache.get(cleanTitle, hintType)?.let { cached ->
            if (cached.verified && !cached.imdbId.isNullOrBlank()) {
                return@withContext cached
            }
        }

        Log.d(TAG, "Resolviendo title=\"$cleanTitle\" (raw=\"$rawTitle\", hintType=$hintType)")

        // 1. Intentar TMDB si hay API key configurada
        if (apiKey.trim().length >= 10) {
            val tmdbMatch = resolveViaTmdb(apiKey.trim(), cleanTitle, hintType, yearHint)
            if (tmdbMatch != null && tmdbMatch.verified) {
                cache.put(hintType, tmdbMatch)
                Log.d(TAG, "TMDB OK -> title=${tmdbMatch.title} imdb=${tmdbMatch.imdbId} type=${tmdbMatch.mediaType}")
                return@withContext tmdbMatch
            }
        }

        // 2. Fallback automático a Cinemeta (no requiere API key y devuelve tt... directo)
        val cinemetaMatch = resolveViaCinemeta(cleanTitle, hintType, yearHint)
        if (cinemetaMatch != null && cinemetaMatch.verified) {
            cache.put(hintType, cinemetaMatch)
            Log.d(TAG, "Cinemeta OK -> title=${cinemetaMatch.title} imdb=${cinemetaMatch.imdbId} type=${cinemetaMatch.mediaType}")
            return@withContext cinemetaMatch
        }

        Log.w(TAG, "No se encontró tt para \"$cleanTitle\"")
        CompanionResolvedMatch(
            title = cleanTitle,
            year = yearHint.orEmpty(),
            verified = false
        )
    }

    private fun extractCleanTitle(raw: String): String {
        val noise = setOf(
            "prime video", "netflix", "disney+", "youtube", "ver ahora",
            "watch now", "continuar viendo", "continue watching", "gratis", "free",
            "esperando companeon", "abema", "hulu", "u-next"
        )
        val firstSegment = raw
            .split("·", "|", "\n", "•")
            .map { it.substringBefore(",").trim() }
            .firstOrNull { seg ->
                seg.length >= 2 &&
                !seg.matches(Regex("""^\d{4}$""")) &&
                noise.none { seg.equals(it, ignoreCase = true) }
            }
            .orEmpty()

        return firstSegment.replace(Regex("""[!?.]+$"""), "").trim()
    }

    private fun resolveViaTmdb(
        apiKey: String,
        cleanTitle: String,
        hintType: String?,
        yearHint: String?
    ): CompanionResolvedMatch? {
        return try {
            val encodedQuery = URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8.name())
            val encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name())
            val body = httpGet(
                "https://api.themoviedb.org/3/search/multi?api_key=$encodedKey&query=$encodedQuery&include_adult=false"
            )
            val results = JSONObject(body).optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            var bestObj: JSONObject? = null
            var bestScore = Int.MIN_VALUE
            val normQuery = cleanTitle.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim()

            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val mediaType = item.optString("media_type", "")
                if (mediaType != "movie" && mediaType != "tv") continue

                val candidateTitle = if (mediaType == "movie") {
                    item.optString("title", "")
                } else {
                    item.optString("name", "")
                }.trim()
                val id = item.optLong("id", -1L)
                if (candidateTitle.isBlank() || id <= 0L) continue

                val dateStr = if (mediaType == "movie") {
                    item.optString("release_date", "")
                } else {
                    item.optString("first_air_date", "")
                }
                val year = if (dateStr.length >= 4) dateStr.substring(0, 4) else ""

                val normCand = candidateTitle.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                var score = when {
                    normCand == normQuery -> 1000
                    normCand.contains(normQuery) || normQuery.contains(normCand) -> 600
                    else -> 100
                }
                if (!hintType.isNullOrBlank()) {
                    val expected = if (hintType == "series") "tv" else "movie"
                    if (mediaType == expected) score += 250
                }
                if (!yearHint.isNullOrBlank() && year == yearHint) score += 200
                score += minOf(50, item.optDouble("popularity", 0.0).toInt())

                if (score > bestScore) {
                    bestScore = score
                    bestObj = item
                }
            }

            val chosen = bestObj ?: return null
            val tmdbMedia = chosen.optString("media_type", "movie")
            val tmdbNumericId = chosen.optLong("id", -1L).toString()
            val imdbId = fetchImdbId(encodedKey, tmdbNumericId, tmdbMedia) ?: return null

            val streamType = if (tmdbMedia == "tv") "series" else "movie"
            val formattedTmdbId = if (streamType == "series") "$tmdbNumericId:1:1" else tmdbNumericId
            val resolvedTitle = if (tmdbMedia == "movie") {
                chosen.optString("title", cleanTitle)
            } else {
                chosen.optString("name", cleanTitle)
            }.trim().ifBlank { cleanTitle }
            val dateStr = if (tmdbMedia == "movie") {
                chosen.optString("release_date", "")
            } else {
                chosen.optString("first_air_date", "")
            }
            val year = if (dateStr.length >= 4) dateStr.substring(0, 4) else yearHint.orEmpty()

            CompanionResolvedMatch(
                title = resolvedTitle,
                tmdbId = formattedTmdbId,
                imdbId = imdbId,
                mediaType = streamType,
                year = year,
                verified = true
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error TMDB: ${e.message}")
            null
        }
    }

    private fun resolveViaCinemeta(
        cleanTitle: String,
        hintType: String?,
        yearHint: String?
    ): CompanionResolvedMatch? {
        val types = if (hintType.equals("series", true) || hintType.equals("tv", true)) {
            listOf("series", "movie")
        } else {
            listOf("movie", "series")
        }
        val encoded = URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8.name())

        for (type in types) {
            try {
                val body = httpGet("https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json")
                val metas = JSONObject(body).optJSONArray("metas") ?: continue
                for (i in 0 until metas.length()) {
                    val item = metas.optJSONObject(i) ?: continue
                    val imdb = item.optString("imdb_id").ifBlank { item.optString("id") }.trim()
                    if (imdb.matches(Regex("""tt\d+"""))) {
                        val name = item.optString("name", cleanTitle).trim().ifBlank { cleanTitle }
                        val releaseInfo = item.optString("releaseInfo", "")
                        val year = if (releaseInfo.length >= 4) releaseInfo.substring(0, 4) else yearHint.orEmpty()
                        return CompanionResolvedMatch(
                            title = name,
                            tmdbId = "",
                            imdbId = imdb,
                            mediaType = type,
                            year = year,
                            verified = true
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error Cinemeta ($type): ${e.message}")
            }
        }
        return null
    }

    private fun fetchImdbId(encodedKey: String, numericId: String, tmdbMedia: String): String? {
        return try {
            val body = httpGet(
                "https://api.themoviedb.org/3/$tmdbMedia/$numericId/external_ids?api_key=$encodedKey"
            )
            val imdb = JSONObject(body).optString("imdb_id", "").trim()
            if (imdb.matches(Regex("""tt\d+"""))) imdb else null
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
