package com.next.companion

data class ScreenCacheEntry(
    val title: String,
    val hintType: String? = null,
    val year: String? = null,
    val tmdbId: String = "",
    val imdbId: String? = null,
    val mediaType: String = "",
    val verified: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis()
)

object ScreenCacheStore {
    private const val MAX_ITEMS = 25
    private val lock = Any()
    private val items = ArrayDeque<ScreenCacheEntry>()

    fun put(entry: ScreenCacheEntry) {
        synchronized(lock) {
            items.removeAll { it.title.equals(entry.title, ignoreCase = true) }
            items.addFirst(entry)
            while (items.size > MAX_ITEMS) {
                items.removeLast()
            }
        }
    }

    fun getLatest(maxAgeMs: Long = 20_000L): ScreenCacheEntry? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val first = items.firstOrNull() ?: return null
            return if (now - first.lastSeenAt <= maxAgeMs) first else null
        }
    }

    fun ScreenCacheStore.snapshot(): List<ScreenCacheEntry> = synchronized(lock) { items.toList() }

    fun clear() = synchronized(lock) { items.clear() }
}
