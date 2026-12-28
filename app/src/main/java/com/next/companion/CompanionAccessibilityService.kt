package com.next.companion

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CompanionAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val TAG = "CompanionSvc"
        private const val DEBOUNCE_MS = 300L
        private const val DUPLICATE_WINDOW_MS = 2_500L
        private const val CLICK_TRIGGER_WINDOW_MS = 4_000L
        private const val TRIGGER_COOLDOWN_MS = 3_500L

        private const val DEFAULT_PACKAGE = "com.amazon.amazonvideo.livingroom"

        val PROVIDER_PACKAGES: Map<String, String> = mapOf(
            "com.amazon.amazonvideo.livingroom" to "Prime Video",
            "jp.happyon.android" to "Hulu JP",
            "com.netflix.ninja" to "Netflix",
            "com.disney.disneyplus" to "Disney+",
            "com.apple.atve.androidtv.appletv" to "Apple TV+",
            "com.hulu.livingroomplus" to "Hulu"
        )

        private val PLAY_WORDS = listOf(
            "ver ahora", "mirar ahora", "watch now", "reproducir ahora", "play now", "continue watching", "continuar viendo"
        )

        private val IGNORED_PACKAGES = PROVIDER_PACKAGES.keys + setOf(
            "com.streamnext.tv",
            "com.next.companion"
        )

        private val NOISE_EXACT = setOf(
            "ver ahora", "watch now", "play", "reproducir", "temporadas", "temp", "seasons",
            "episodios", "episodes", "más información", "more info", "buscar", "search",
            "inicio", "home", "en vivo", "live", "mi lista", "my list", "siguiente", "next",
            "stream sources", "cuenta conectada", "patrocinado", "actualizar caché",
            "abrir ajustes de accesibilidad", "cargando", "error", "en espera", "times gone by",
            "abema", "tus apps"
        )

        private val NOISE_CONTAINS = listOf(
            "recomendaciones", "seguir mirando", "más vendidas", "tendencia",
            "stream sources", "cuenta conectada", "configurar", "next companion",
            "patrocinado", "videos recomendados", "explora contenido",
            "películas y programas", "temporada ", "season ", "episodio ", "episode ",
            "ajustes de accesibilidad", "actualizar caché", "si te gusta ",
            "nuevos lanzamientos", "noticias de último momento", "free streaming",
            "presented by", "costo:", "fresh rating", "rotten tomatoes", "times gone by"
        )

        private val PROVIDER_SUFFIX_REGEX = Regex(
            """(?i),\s*(prime video|netflix|disney\+|hulu|max|hbo max|apple tv\+|crunchyroll|youtube|fast tv)\s*$"""
        )
        private val YEAR_REGEX = Regex("""\b(19\d\d|20\d\d)\b""")
        private val DURATION_REGEX = Regex("""^\d+\s*(h|min|m|s|temp\.?).*$""", RegexOption.IGNORE_CASE)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val matchCache by lazy { CompanionMatchCache(applicationContext) }
    private val tmdbResolver by lazy { CompanionTmdbResolver(matchCache) }

    private var pendingScan: Runnable? = null
    private var lastPublishedTitle: String? = null
    private var lastPublishedAt: Long = 0L
    private var lastLauncherFocusAt: Long = 0L
    private var lastTriggeredKey: String = ""
    private var lastTriggeredAt: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        Log.d(TAG, "Servicio conectado (proveedores: ${PROVIDER_PACKAGES.values.joinToString()})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val evt = event ?: return
        val pkg = evt.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return

        val matchedProviderPkg = PROVIDER_PACKAGES.keys.firstOrNull { pkg.startsWith(it) }

        // 1. Disparador explícito en cualquier app de streaming soportada
        if (evt.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && matchedProviderPkg != null) {
            val label = (evt.text.joinToString(" ") + " " +
                evt.contentDescription?.toString().orEmpty()).lowercase()
            if (PLAY_WORDS.any { label.contains(it) }) {
                Log.d(TAG, "Clic explícito en ${PROVIDER_PACKAGES[matchedProviderPkg]} ($matchedProviderPkg) label=$label")
                onPlayPressed(matchedProviderPkg)
                return
            }
        }

        // 2. Respaldo: LauncherX abre un proveedor soportado tras pulsar la tarjeta
        if (evt.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && matchedProviderPkg != null) {
            val now = SystemClock.elapsedRealtime()
            val sinceFocus = now - lastLauncherFocusAt
            if (lastLauncherFocusAt > 0L && sinceFocus in 0..CLICK_TRIGGER_WINDOW_MS) {
                Log.d(TAG, "Transición hacia ${PROVIDER_PACKAGES[matchedProviderPkg]} (${sinceFocus}ms tras foco)")
                lastLauncherFocusAt = 0L
                onPlayPressed(matchedProviderPkg)
            }
            return
        }

        if (IGNORED_PACKAGES.any { pkg.startsWith(it) }) return

        when (evt.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                if (pkg.contains("launcherx")) {
                    lastLauncherFocusAt = SystemClock.elapsedRealtime()
                }
                scheduleScan()
            }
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
        val title = texts.firstNotNullOfOrNull { sanitizeTitle(it) } ?: return

        val now = System.currentTimeMillis()
        val isDuplicate = title.equals(lastPublishedTitle, ignoreCase = true) &&
            (now - lastPublishedAt) < DUPLICATE_WINDOW_MS

        lastPublishedTitle = title
        lastPublishedAt = now

        val cached = matchCache.get(title, hintType)
        ScreenCacheStore.put(
            ScreenCacheEntry(
                title = cached?.title?.ifBlank { title } ?: title,
                hintType = hintType,
                year = cached?.year?.ifBlank { year.orEmpty() } ?: year,
                tmdbId = cached?.tmdbId.orEmpty(),
                imdbId = cached?.imdbId,
                mediaType = cached?.mediaType.orEmpty(),
                verified = cached?.verified == true,
                lastSeenAt = now
            )
        )

        if (isDuplicate && cached != null) return

        val apiKey = CompanionTmdbKeyProvider.resolveKey(applicationContext)
        if (apiKey.length < 10) return

        serviceScope.launch {
            val resolved = tmdbResolver.resolve(apiKey, title, hintType, year)
            ScreenCacheStore.put(
                ScreenCacheEntry(
                    title = resolved.title.ifBlank { title },
                    hintType = hintType,
                    year = resolved.year.ifBlank { year.orEmpty() },
                    tmdbId = resolved.tmdbId,
                    imdbId = resolved.imdbId,
                    mediaType = resolved.mediaType,
                    verified = resolved.verified,
                    lastSeenAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun onPlayPressed(targetPackage: String) {
        val entry = ScreenCacheStore.getLatest(maxAgeMs = 60_000L) ?: run {
            Log.w(TAG, "onPlayPressed sin entrada vigente en ScreenCacheStore")
            return
        }
        if (entry.title.equals("En espera", ignoreCase = true)) return

        serviceScope.launch {
            val match = if (!entry.imdbId.isNullOrBlank()) {
                CompanionResolvedMatch(
                    title = entry.title,
                    tmdbId = entry.tmdbId,
                    imdbId = entry.imdbId,
                    mediaType = entry.mediaType,
                    year = entry.year.orEmpty(),
                    verified = entry.verified
                )
            } else {
                val apiKey = CompanionTmdbKeyProvider.resolveKey(applicationContext)
                if (apiKey.length < 10) return@launch
                tmdbResolver.resolve(apiKey, entry.title, entry.hintType, entry.year)
            }

            val imdb = match.imdbId?.trim().orEmpty()
            if (imdb.isBlank() || imdb == "tt0438001") return@launch

            val effectivePkg = PROVIDER_PACKAGES.keys.firstOrNull { targetPackage.startsWith(it) }
                ?: DEFAULT_PACKAGE
            val triggerKey = "$effectivePkg:$imdb"
            val now = SystemClock.elapsedRealtime()
            if (triggerKey == lastTriggeredKey && (now - lastTriggeredAt) < TRIGGER_COOLDOWN_MS) {
                Log.d(TAG, "Disparo duplicado bloqueado para $triggerKey")
                return@launch
            }
            lastTriggeredKey = triggerKey
            lastTriggeredAt = now

            Log.d(TAG, "Lanzando Stream-Next -> pkg=$effectivePkg title=${match.title} imdb=$imdb type=${match.mediaType}")
            LaunchStreamNext.open(
                applicationContext,
                match,
                targetPackage = effectivePkg
            )
        }
    }

    private fun sanitizeTitle(candidate: String): String? {
        var clean = candidate.replace('\n', ' ').replace('\r', ' ').replace(Regex("""\s+"""), " ").trim()
        if (clean.length !in 2..80) return null

        val lower = clean.lowercase()
        if (lower in NOISE_EXACT) return null
        if (NOISE_CONTAINS.any { lower.contains(it) }) return null
        if (lower.startsWith("http") || clean.startsWith("•")) return null
        if (YEAR_REGEX.matches(lower)) return null
        if (DURATION_REGEX.matches(lower)) return null
        if (Regex("""(?i)^(columna|column|fila|row)\s+\d+$""").matches(lower)) return null
        if (clean.contains("costo:", ignoreCase = true) || clean.contains("¥")) return null

        clean = PROVIDER_SUFFIX_REGEX.replace(clean, "").trim()
        return clean.takeIf { it.length >= 2 }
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
        serviceScope.cancel()
        isRunning = false
        super.onDestroy()
    }
}
