package com.next.companion

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class CompanionResolvedMatch(
    val title: String,
    val tmdbId: String = "",
    val imdbId: String? = null,
    val mediaType: String = "", // "movie" | "series" | ""
    val year: String = "",
    val verified: Boolean = false,
    val resolvedAtMs: Long = 0L
)

class CompanionMatchCache(
    context: Context,
    private val ttlMs: Long = 24 * 60 * 60 * 1000L,
    private val maxEntries: Int = 128
) {
    private val file = File(context.filesDir, "companion_tmdb_cache_24h.json")
    private val lock = Any()
    private val entries = LinkedHashMap<String, CompanionResolvedMatch>(maxEntries, 0.75f, true)

    init {
        loadFromDisk()
    }

    private fun keyOf(title: String, hintType: String?): String {
        val norm = title.lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
        val hint = hintType?.trim()?.lowercase(Locale.US).orEmpty()
        return if (hint.isBlank()) norm else "$hint:$norm"
    }

    fun get(title: String, hintType: String?): CompanionResolvedMatch? {
        val key = keyOf(title, hintType)
        if (key.isBlank()) return null
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val item = entries[key] ?: return null
            if (now - item.resolvedAtMs > ttlMs) {
                entries.remove(key)
                persist()
                return null
            }
            return item
        }
    }

    fun put(hintType: String?, match: CompanionResolvedMatch) {
        val key = keyOf(match.title, hintType)
        if (key.isBlank()) return
        synchronized(lock) {
            entries[key] = match.copy(resolvedAtMs = System.currentTimeMillis())
            while (entries.size > maxEntries) {
                val eldest = entries.keys.firstOrNull() ?: break
                entries.remove(eldest)
            }
            persist()
        }
    }

    private fun loadFromDisk() {
        if (!file.exists()) return
        try {
            val root = JSONObject(file.readText())
            val now = System.currentTimeMillis()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = root.optJSONObject(k) ?: continue
                val ts = obj.optLong("resolvedAtMs", 0L)
                if (now - ts > ttlMs) continue
                val title = obj.optString("title", "").trim()
                if (title.isBlank()) continue
                entries[k] = CompanionResolvedMatch(
                    title = title,
                    tmdbId = obj.optString("tmdbId", ""),
                    imdbId = obj.optString("imdbId").takeIf { it.isNotBlank() },
                    mediaType = obj.optString("mediaType", ""),
                    year = obj.optString("year", ""),
                    verified = obj.optBoolean("verified", false),
                    resolvedAtMs = ts
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun persist() {
        try {
            val root = JSONObject()
            for ((k, v) in entries) {
                root.put(
                    k,
                    JSONObject()
                        .put("title", v.title)
                        .put("tmdbId", v.tmdbId)
                        .put("imdbId", v.imdbId ?: "")
                        .put("mediaType", v.mediaType)
                        .put("year", v.year)
                        .put("verified", v.verified)
                        .put("resolvedAtMs", v.resolvedAtMs)
                )
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}
