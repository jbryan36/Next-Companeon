package com.next.companion

data class ScreenCacheEntry(
    val title: String,
    val hintType: String? = null, // "series", "movie" o null
    val year: String? = null,
    val lastSeenAt: Long = System.currentTimeMillis()
)

object ScreenCacheStore {
    private const val MAX_ENTRIES = 50
    private val lock = Any()
    private val entries = LinkedHashMap<String, ScreenCacheEntry>(MAX_ENTRIES, 0.75f, true)

    fun put(title: String, hintType: String? = null, year: String? = null) {
        val clean = title.trim()
        if (clean.length < 2) return
        val key = clean.lowercase()

        synchronized(lock) {
            val existing = entries[key]
            entries[key] = ScreenCacheEntry(
                title = clean,
                hintType = hintType ?: existing?.hintType,
                year = year ?: existing?.year,
                lastSeenAt = System.currentTimeMillis()
            )
            while (entries.size > MAX_ENTRIES) {
                val eldest = entries.keys.firstOrNull() ?: break
                entries.remove(eldest)
            }
        }
    }

    fun getLatest(maxAgeMs: Long = 20_000L): ScreenCacheEntry? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val latest = entries.values.maxByOrNull { it.lastSeenAt } ?: return null
            return if (now - latest.lastSeenAt <= maxAgeMs) latest else null
        }
    }

    fun getAll(): List<ScreenCacheEntry> {
        synchronized(lock) {
            return entries.values.sortedByDescending { it.lastSeenAt }
        }
    }
}
