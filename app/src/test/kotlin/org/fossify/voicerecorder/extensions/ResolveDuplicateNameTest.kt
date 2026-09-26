package org.fossify.voicerecorder.extensions

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [resolveDuplicateName], per the recording-name-editor feature
 * doc §1 / §6.2 / §6.3.
 *
 * Confirms: (1) no numbered-suffix probing -- `exists` is consulted exactly
 * once ("a single pure call, no loop", §1); (2) the default-name generator
 * runs only on an actual collision, never speculatively; (3) the exact
 * "$requested.$extension" candidate-path format handed to `exists`; (4) the
 * exact "$requested $defaultBaseName" fallback format on collision.
 */
class ResolveDuplicateNameTest {

    @Test
    fun noCollisionReturnsRequestedNameUnchanged() {
        val result = resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { "unused" },
            exists = { false }
        )
        assertEquals("meeting", result)
    }

    @Test
    fun noCollisionDoesNotInvokeDefaultNameGenerator() {
        var defaultNameCalls = 0
        resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { defaultNameCalls++; "unused" },
            exists = { false }
        )
        assertEquals(0, defaultNameCalls)
    }

    @Test
    fun collisionAppendsDefaultBaseNameAfterASpace() {
        val result = resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { "20260926_120000" },
            exists = { true }
        )
        assertEquals("meeting 20260926_120000", result)
    }

    @Test
    fun collisionInvokesDefaultNameGeneratorExactlyOnce() {
        var defaultNameCalls = 0
        resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { defaultNameCalls++; "fallback" },
            exists = { true }
        )
        assertEquals(1, defaultNameCalls)
    }

    @Test
    fun existsIsConsultedExactlyOnce() {
        var existsCalls = 0
        resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { "fallback" },
            exists = { existsCalls++; true }
        )
        assertEquals(1, existsCalls)
    }

    @Test
    fun candidatePathIsRequestedNameDotExtension() {
        var seenPath: String? = null
        resolveDuplicateName(
            requested = "meeting",
            extension = "m4a",
            getDefaultBaseName = { "fallback" },
            exists = { path -> seenPath = path; false }
        )
        assertEquals("meeting.m4a", seenPath)
    }

    @Test
    fun candidatePathUsesGivenExtensionNotAHardcodedOne() {
        var seenPath: String? = null
        resolveDuplicateName(
            requested = "note",
            extension = "ogg",
            getDefaultBaseName = { "fallback" },
            exists = { path -> seenPath = path; false }
        )
        assertEquals("note.ogg", seenPath)
    }
}
