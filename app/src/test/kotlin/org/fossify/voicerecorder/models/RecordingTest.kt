package org.fossify.voicerecorder.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for [Recording.isMp3] (continue-recording feature doc §5.3 / §7.1). */
class RecordingTest {

    private fun recording(title: String) = Recording(
        id = 1,
        title = title,
        path = "",
        timestamp = 0L,
        duration = 0,
        size = 0
    )

    // T22
    @Test
    fun mp3ExtensionIsMatchedCaseInsensitively() {
        assertTrue(recording("a.mp3").isMp3())
        assertTrue(recording("A.MP3").isMp3())
        assertTrue(recording("Meeting.Mp3").isMp3())
    }

    // T22
    @Test
    fun otherNamesAreNotMp3() {
        assertFalse(recording("a.m4a").isMp3())
        assertFalse(recording("a.ogg").isMp3())
        assertFalse(recording("mp3").isMp3())
        assertFalse(recording("a.mp3.bak").isMp3())
    }
}
