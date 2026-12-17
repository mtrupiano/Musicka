package com.mtrupiano.musicka.playback

import android.content.Context
import androidx.core.content.edit

/** Persists the play queue so it survives process death. */
class QueueStore(context: Context) {
    private val prefs = context.getSharedPreferences("queue", Context.MODE_PRIVATE)

    data class Saved(val trackIds: List<Long>, val currentId: Long?, val positionMs: Long, val shuffle: Boolean, val repeatMode: Int)

    fun save(saved: Saved) {
        prefs.edit {
            putString("ids", saved.trackIds.joinToString(","))
            putLong("current", saved.currentId ?: -1)
            putLong("position", saved.positionMs)
            putBoolean("shuffle", saved.shuffle)
            putInt("repeat", saved.repeatMode)
        }
    }

    fun load(): Saved? {
        val ids = prefs.getString("ids", null)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()
        if (ids.isEmpty()) return null
        return Saved(
            trackIds = ids,
            currentId = prefs.getLong("current", -1).takeIf { it >= 0 },
            positionMs = prefs.getLong("position", 0),
            shuffle = prefs.getBoolean("shuffle", false),
            repeatMode = prefs.getInt("repeat", 0),
        )
    }
}
