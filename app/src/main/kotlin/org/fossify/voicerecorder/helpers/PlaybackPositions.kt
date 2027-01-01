package org.fossify.voicerecorder.helpers

import android.content.Context
import androidx.core.content.edit
import org.fossify.voicerecorder.models.Recording

internal fun validPosition(positionMs: Int, durationMs: Int): Int =
    if (positionMs in 1 until durationMs) positionMs else 0

class PlaybackPositions(context: Context) {
    private val prefs = context.getSharedPreferences("playback_positions", Context.MODE_PRIVATE)

    fun read(recording: Recording, durationMs: Int): Int {
        val saved = prefs.getInt(recording.playbackKey, 0)
        val position = validPosition(saved, durationMs)
        if (position != saved) clear(recording)
        return position
    }

    fun save(recording: Recording, positionMs: Int, durationMs: Int) {
        if (validPosition(positionMs, durationMs) != 0) {
            prefs.edit { putInt(recording.playbackKey, positionMs) }
        } else {
            clear(recording)
        }
    }

    fun clear(recording: Recording) {
        prefs.edit { remove(recording.playbackKey) }
    }
}
