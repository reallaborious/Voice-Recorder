package org.fossify.voicerecorder.helpers

import org.fossify.voicerecorder.models.Recording

enum class RecordingOrder {
    NEWEST, OLDEST, FILENAME_ASC, FILENAME_DESC;

    fun comparator(): Comparator<Recording> {
        val filename = compareBy<Recording, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
            .thenBy { it.title }
            .thenBy { it.path }
        return when (this) {
            NEWEST -> compareByDescending<Recording> { it.timestamp }.then(filename)
            OLDEST -> compareBy<Recording> { it.timestamp }.then(filename)
            FILENAME_ASC -> filename
            FILENAME_DESC -> filename.reversed()
        }
    }
}

enum class PlaybackStep { PREVIOUS, NEXT, COMPLETION }

fun List<Recording>.adjacent(current: Recording?, step: PlaybackStep): Recording? {
    if (isEmpty()) return null
    val index = indexOfFirst { it.path == current?.path }
    return when (step) {
        PlaybackStep.PREVIOUS -> when (index) {
            -1 -> null
            0 -> last()
            else -> get(index - 1)
        }
        PlaybackStep.NEXT -> get((index + 1) % size)
        PlaybackStep.COMPLETION -> if (index < 0) null else getOrNull(index + 1)
    }
}
