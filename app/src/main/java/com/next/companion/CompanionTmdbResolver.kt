package com.next.companion

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

class CompanionTmdbResolver(private val cache: CompanionMatchCache) {

    suspend fun resolve(
        apiKey: String,
        rawTitle: String,
        hintType: String?,
        yearHint: String?
    ): CompanionResolvedMatch = withContext(Dispatchers.IO) {
        val cleanTitle = rawTitle.trim()
        cache.get(cleanTitle, hintType)?.let { return@withContext it }

        if (apiKey.length < 10) {
            return@withContext CompanionResolvedMatch(
                title = cleanTitle,
                year = yearHint.orEmpty(),
                verified = false
            )
        }

        try {
            val encodedQuery = URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8.name())
            val encodedKey = URLEncoder.encode(apiKey.trim(), StandardCharsets.UTF_8.name())
            val body = httpGet(
                "https://api.themoviedb.org/3/search/multi?api_key=$encodedKey&query=$encodedQuery&include_adult=false"
            )
            val results = JSONObject(body).optJSONArray("results")
            if (results == null || results.length() == 0) {
                return@withContext CompanionResolvedMatch(title = cleanTitle, verified = false)
            }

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

            val chosen = bestObj ?: return@withContext CompanionResolvedMatch(title = cleanTitle, verified = false)
            val tmdbMedia = chosen.optString("media_type", "movie")
            val tmdbNumericId = chosen.optLong("id", -1L).toString()
            val imdbId = fetchImdbId(encodedKey, tmdbNumericId, tmdbMedia)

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

            val match = CompanionResolvedMatch(
                title = resolvedTitle,
                tmdbId = formattedTmdbId,
                imdbId = imdbId,
                mediaType = streamType,
                year = year,
                verified = true
            )
            cache.put(hintType, match)
            match
        } catch (_: Exception) {
            CompanionResolvedMatch(title = cleanTitle, year = yearHint.orEmpty(), verified = false)
        }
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
