package com.next.companion

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

class ScreenCacheProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.next.companion.cache"
        private const val CODE_LATEST = 1
        private const val CODE_ALL = 2

        private val COLUMNS = arrayOf(
    "title",
    "hint_type",
    "year",
    "tmdb_id",
    "imdb_id",
    "media_type",
    "tmdb_verified",
    "last_seen_at"
)

private fun MatrixCursor.addCacheRow(e: ScreenCacheEntry) {
    addRow(
        arrayOf(
            e.title,
            e.hintType,
            e.year,
            e.tmdbId,
            e.imdbId,
            e.mediaType,
            if (e.verified) 1 else 0,
            e.lastSeenAt
        )
    )
}
        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, "latest", CODE_LATEST)
            addURI(AUTHORITY, "all", CODE_ALL)
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(COLUMNS)
when (uriMatcher.match(uri)) {
    CODE_LATEST -> {
        ScreenCacheStore.getLatest()?.let { e ->
            cursor.addCacheRow(e)
        }
    }
    CODE_ALL -> {
        for (e in ScreenCacheStore.getAll()) {
            cursor.addCacheRow(e)
        }
    }
}
return cursor
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
