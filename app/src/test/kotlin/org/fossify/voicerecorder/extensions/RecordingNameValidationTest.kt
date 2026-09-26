package org.fossify.voicerecorder.extensions

import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.helpers.MAX_RECORDING_NAME_BYTES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for [String.recordingNameErrorRes], per the recording-name-editor
 * feature doc §6.2 / §8.1.
 *
 * Scope note: [org.fossify.commons.extensions.isAValidFilename] is an external
 * dependency (org.fossify:commons); its exact character-rejection rules are not
 * re-verified here -- see the feature doc §12's "not confirmed" note. Tests that
 * exercise the `invalid_name` branch use '/' as the rejected character, since a
 * path separator is rejected by any reasonable filename validator on every
 * target platform. Tests that exercise the ISO-control branch are independent
 * of isAValidFilename()'s behaviour entirely, since that check is a separate,
 * OR-ed condition in the function under test.
 */
class RecordingNameValidationTest {

    // ---- empty ----

    @Test
    fun emptyNameYieldsCannotBeEmptyError() {
        assertEquals(
            org.fossify.commons.R.string.filename_cannot_be_empty,
            "".recordingNameErrorRes()
        )
    }

    // ---- leading dot ----

    @Test
    fun soleDotYieldsNoLeadingDotError() {
        assertEquals(
            R.string.recording_name_no_leading_dot,
            ".".recordingNameErrorRes()
        )
    }

    @Test
    fun leadingDotYieldsNoLeadingDotError() {
        assertEquals(
            R.string.recording_name_no_leading_dot,
            ".hidden".recordingNameErrorRes()
        )
    }

    @Test
    fun leadingDotTakesPrecedenceOverInvalidCharacter() {
        // Also contains '/', which would independently fail isAValidFilename();
        // the leading-dot branch must still win because it is checked first.
        assertEquals(
            R.string.recording_name_no_leading_dot,
            "./bad".recordingNameErrorRes()
        )
    }

    @Test
    fun leadingDotTakesPrecedenceOverTooLong() {
        val tooLong = "." + "a".repeat(MAX_RECORDING_NAME_BYTES)
        assertEquals(
            R.string.recording_name_no_leading_dot,
            tooLong.recordingNameErrorRes()
        )
    }

    // ---- invalid filename / control characters ----

    @Test
    fun pathSeparatorYieldsInvalidNameError() {
        assertEquals(
            org.fossify.commons.R.string.invalid_name,
            "my/recording".recordingNameErrorRes()
        )
    }

    @Test
    fun nulControlCharacterYieldsInvalidNameError() {
        // Caught independently by `any { it.isISOControl() }`, regardless of
        // whatever isAValidFilename() itself does with control characters.
        assertEquals(
            org.fossify.commons.R.string.invalid_name,
            "record\u0000ing".recordingNameErrorRes()
        )
    }

    @Test
    fun newlineControlCharacterYieldsInvalidNameError() {
        assertEquals(
            org.fossify.commons.R.string.invalid_name,
            "record\ning".recordingNameErrorRes()
        )
    }

    @Test
    fun invalidCharacterTakesPrecedenceOverTooLong() {
        val tooLongAndInvalid = "a".repeat(MAX_RECORDING_NAME_BYTES) + "/"
        assertEquals(
            org.fossify.commons.R.string.invalid_name,
            tooLongAndInvalid.recordingNameErrorRes()
        )
    }

    // ---- too long (UTF-8 byte length, not character length) ----

    @Test
    fun nameAtByteLimitIsValid() {
        val atLimit = "a".repeat(MAX_RECORDING_NAME_BYTES)
        assertNull(atLimit.recordingNameErrorRes())
    }

    @Test
    fun nameOneByteOverLimitYieldsTooLongError() {
        val overLimit = "a".repeat(MAX_RECORDING_NAME_BYTES + 1)
        assertEquals(
            R.string.recording_name_too_long,
            overLimit.recordingNameErrorRes()
        )
    }

    @Test
    fun multiByteCharactersAreCountedAsBytesNotCharacters() {
        // 'e' with acute (U+00E9) is 2 bytes in UTF-8: half as many characters as
        // MAX_RECORDING_NAME_BYTES reach the byte limit exactly, and one more
        // character exceeds it -- proving the limit is enforced in UTF-8 bytes,
        // not in Kotlin/UTF-16 character count.
        val charsAtByteLimit = MAX_RECORDING_NAME_BYTES / 2
        val atByteLimit = "\u00e9".repeat(charsAtByteLimit)
        assertNull(atByteLimit.recordingNameErrorRes())

        val overByteLimit = "\u00e9".repeat(charsAtByteLimit + 1)
        assertEquals(
            R.string.recording_name_too_long,
            overByteLimit.recordingNameErrorRes()
        )
    }

    // ---- valid names ----

    @Test
    fun ordinaryNameIsValid() {
        assertNull("Recording".recordingNameErrorRes())
    }

    @Test
    fun nameWithSpacesAndUnderscoresIsValid() {
        assertNull("Meeting Notes_2026".recordingNameErrorRes())
    }
}
