package com.next.companion

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class CompanionAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val DEBOUNCE_MS = 300L

        private val IGNORED_PACKAGES = setOf(
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "com.streamnext.tv",
            "com.next.companion",
            "com.disney.disneyplus",
            "com.apple.atve.androidtv.appletv",
            "com.hulu.livingroomplus",
            "jp.happyon.android"
        )

        private val NOISE_EXACT = setOf(
            "ver ahora", "watch now", "play", "reproducir", "temporadas", "seasons",
            "episodios", "episodes", "más información", "more info", "buscar", "search",
            "inicio", "home", "en vivo", "live", "mi lista", "my list", "siguiente", "next",
            "stream sources", "cuenta conectada", "patrocinado", "actualizar caché",
            "abrir ajustes de accesibilidad"
        )

        private val NOISE_CONTAINS = listOf(
            "recomendaciones", "seguir mirando", "más vendidas", "tendencia",
            "stream sources", "cuenta conectada", "configurar", "next companion",
            "patrocinado", "videos recomendados", "explora contenido",
            "películas y programas", "temporada ", "season ", "episodio ", "episode ",
            "ajustes de accesibilidad", "actualizar caché"
        )

        private val YEAR_REGEX = Regex("""\b(19\d\d|20\d\d)\b""")
        private val DURATION_REGEX = Regex("""^\d+\s*(h|min|m|s|temp\.?).*$""", RegexOption.IGNORE_CASE)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pendingScan: Runnable? = null
    private var lastPublishedTitle: String? = null
    private var lastPublishedAt: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isBlank() || IGNORED_PACKAGES.any { pkg.startsWith(it) }) return

        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> scheduleScan()
        }
    }

    private fun scheduleScan() {
        pendingScan?.let { handler.removeCallbacks(it) }
        val task = Runnable { scanCurrentWindow() }
        pendingScan = task
        handler.postDelayed(task, DEBOUNCE_MS)
    }

    private fun scanCurrentWindow() {
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectTexts(root, texts, depth = 0)
        if (texts.isEmpty()) return

        val joinedLower = texts.joinToString(" ").lowercase()
        val hintType = when {
            joinedLower.contains("temporada") ||
                joinedLower.contains("episodio") ||
                joinedLower.contains("season") ||
                joinedLower.contains("episode") -> "series"
            joinedLower.contains("película") ||
                joinedLower.contains("movie") -> "movie"
            else -> null
        }

        val year = texts.firstNotNullOfOrNull { YEAR_REGEX.find(it)?.value }

        val title = texts.firstOrNull { isLikelyTitle(it) }?.trim() ?: return

        val now = System.currentTimeMillis()
        if (title.equals(lastPublishedTitle, ignoreCase = true) && (now - lastPublishedAt) < 2_500L) {
            ScreenCacheStore.put(
            ScreenCacheEntry(
                title = title,
                hintType = hintType,
                year = year,
                lastSeenAt = now
               )
            )
            return
        }

        lastPublishedTitle = title
        lastPublishedAt = now
        ScreenCacheStore.put(title, hintType, year)
    }

    private fun isLikelyTitle(candidate: String): Boolean {
        val clean = candidate.replace('\n', ' ').replace('\r', ' ').trim()
        val lower = clean.lowercase()
        if (clean.length !in 2..75) return false
        if (lower in NOISE_EXACT) return false
        if (NOISE_CONTAINS.any { lower.contains(it) }) return false
        if (lower.startsWith("http") || clean.startsWith("•")) return false
        if (YEAR_REGEX.matches(lower)) return false
        if (DURATION_REGEX.matches(lower)) return false
        return true
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 8 || out.size >= 40) return

        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }

        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() {
        isRunning = false
    }

    override fun onDestroy() {
        pendingScan?.let { handler.removeCallbacks(it) }
        isRunning = false
        super.onDestroy()
    }
}
