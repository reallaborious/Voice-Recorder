package org.fossify.voicerecorder.extensions

import org.fossify.commons.extensions.isAValidFilename
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.helpers.MAX_RECORDING_NAME_BYTES

fun String?.isAudioMimeType(): Boolean {
    return this?.startsWith("audio") == true
}

/** Validates a recording base name (no extension, already trimmed). Null = usable. */
fun String.recordingNameErrorRes(): Int? = when {
    isEmpty() -> org.fossify.commons.R.string.filename_cannot_be_empty
    startsWith('.') -> R.string.recording_name_no_leading_dot
    !isAValidFilename() || any { it.isISOControl() } -> org.fossify.commons.R.string.invalid_name
    toByteArray(Charsets.UTF_8).size > MAX_RECORDING_NAME_BYTES -> R.string.recording_name_too_long
    else -> null
}

/**
 * Resolves a validated, requested base name against a single existence check.
 * No numbered-suffix probing: a real collision falls back once to a timestamp-suffixed
 * name, which is already guaranteed distinct by [getDefaultBaseName]'s own second-resolution
 * timestamp. Pure: [exists] is injected so this is testable without Android.
 */
fun resolveDuplicateName(
    requested: String,
    extension: String,
    getDefaultBaseName: () -> String,
    exists: (path: String) -> Boolean
): String {
    val candidatePath = "$requested.$extension"
    return if (!exists(candidatePath)) requested else "$requested ${getDefaultBaseName()}"
}
