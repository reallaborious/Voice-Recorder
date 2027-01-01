package org.fossify.voicerecorder.helpers

import org.fossify.voicerecorder.models.Recording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingOrderTest {
    private val a = Recording(1, "alpha.m4a", "/a", 3L, 30, 100)
    private val b = Recording(1, "Bravo.m4a", "/b", 1L, 30, 100)
    private val c = Recording(1, "charlie.m4a", "/c", 2L, 30, 100)
    private val tracks = listOf(b, a, c)

    @Test
    fun onlyUnfinishedPositionsWithinThePreparedDurationAreValid() {
        assertEquals(0, validPosition(-1, 2000))
        assertEquals(0, validPosition(0, 2000))
        assertEquals(1, validPosition(1, 2000))
        assertEquals(1999, validPosition(1999, 2000))
        assertEquals(0, validPosition(2000, 2000))
        assertEquals(0, validPosition(5000, 2000))
        assertEquals(0, validPosition(1, -1))
    }

    @Test
    fun bothDirectionsAndDefaultOrder() {
        assertEquals(listOf(a, c, b), tracks.sortedWith(RecordingOrder.NEWEST.comparator()))
        assertEquals(listOf(b, c, a), tracks.sortedWith(RecordingOrder.OLDEST.comparator()))
        assertEquals(listOf(a, b, c), tracks.sortedWith(RecordingOrder.FILENAME_ASC.comparator()))
        assertEquals(listOf(c, b, a), tracks.sortedWith(RecordingOrder.FILENAME_DESC.comparator()))
    }

    @Test
    fun caseAndDateTiesAreDeterministic() {
        val upper = a.copy(title = "Alpha.m4a", path = "/A")
        val rows = listOf(a, upper, a.copy(path = "/z"))
        RecordingOrder.entries.forEach {
            assertEquals(rows.sortedWith(it.comparator()), rows.reversed().sortedWith(it.comparator()))
        }
    }

    @Test
    fun navigationUsesVisibleRowsEvenWithCollidingOrChangedIds() {
        val selection = a.copy(id = 9)
        assertEquals(b, tracks.adjacent(selection, PlaybackStep.PREVIOUS))
        assertEquals(c, tracks.adjacent(selection, PlaybackStep.NEXT))
        assertEquals(c, tracks.adjacent(selection, PlaybackStep.COMPLETION))
        val filtered = listOf(c, a)
        assertEquals(a, filtered.adjacent(c, PlaybackStep.COMPLETION))
        assertNull(filtered.adjacent(b, PlaybackStep.COMPLETION))
        assertEquals(c, filtered.adjacent(null, PlaybackStep.NEXT))
        assertNull(emptyList<Recording>().adjacent(null, PlaybackStep.NEXT))
    }

    @Test
    fun onlyExplicitNavigationWraps() {
        assertEquals(b, tracks.adjacent(c, PlaybackStep.NEXT))
        assertEquals(c, tracks.adjacent(b, PlaybackStep.PREVIOUS))
        assertNull(tracks.adjacent(c, PlaybackStep.COMPLETION))
        assertNull(listOf(a).adjacent(a, PlaybackStep.COMPLETION))
    }

    @Test
    fun bookmarksTrackFileIdentityAndRejectReplacementMetadata() {
        val original = a.copy(fileIdentity = "12:34")
        val moved = original.copy(title = "new", path = "/new", id = 4)
        assertEquals(original.playbackKey, moved.playbackKey)
        assertNotEquals(original.playbackKey, original.copy(size = 200).playbackKey)
        assertNotEquals(original.playbackKey, original.copy(timestamp = 100).playbackKey)
        assertNotEquals(original.playbackKey, original.copy(fileIdentity = "12:35").playbackKey)
        assertNotEquals(a.playbackKey, a.copy(path = "/new").playbackKey)
    }
}
