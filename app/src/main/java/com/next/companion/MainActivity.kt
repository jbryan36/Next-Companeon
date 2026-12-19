package com.next.companion

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var cacheListText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply { textSize = 22f }
        root.addView(statusText)

        val settingsButton = Button(this).apply {
            text = "Abrir Ajustes de Accesibilidad"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        root.addView(settingsButton)

        val refreshButton = Button(this).apply {
            text = "Actualizar caché"
            setOnClickListener { renderState() }
        }
        root.addView(refreshButton)

        cacheListText = TextView(this).apply {
            textSize = 16f
            setPadding(0, 24, 0, 0)
        }

        val scroll = ScrollView(this).apply { addView(cacheListText) }
        root.addView(scroll)

        setContentView(root)
        renderState()
    }

        val lines = ScreenCacheStore.snapshot().map { e ->
    val parts = buildList {
        val type = e.mediaType.ifBlank { e.hintType.orEmpty() }
        if (type.isNotBlank()) add(type)
        if (!e.year.isNullOrBlank()) add(e.year)
        if (e.verified) add("✓")
    }
    if (parts.isEmpty()) "• ${e.title}" else "• ${e.title} (${parts.joinToString(" · ")})"
}

    override fun onResume() {
        super.onResume()
        renderState()
    }

    private fun renderState() {
        val active = CompanionAccessibilityService.isRunning
        statusText.text = if (active) {
            "Next Companion: ACTIVO"
        } else {
            "Next Companion: INACTIVO (actívalo en Accesibilidad)"
        }

        val items = ScreenCacheStore.getAll()
        cacheListText.text = if (items.isEmpty()) {
            "Sin títulos capturados todavía."
        } else {
            items.joinToString("\n") { e ->
                val meta = listOfNotNull(e.hintType, e.year).joinToString(" · ")
                if (meta.isBlank()) "• ${e.title}" else "• ${e.title} ($meta)"
            }
        }
    }
}
