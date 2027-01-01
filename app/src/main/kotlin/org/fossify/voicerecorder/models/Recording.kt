package org.fossify.voicerecorder.models

data class Recording(
    val id: Int,
    val title: String,
    val path: String,
    val timestamp: Long,
    val duration: Int,
    val size: Int,
    val fileIdentity: String? = null
) {
    // A rename can leave the underlying file intact. For providers without a
    // regular file descriptor, use a path-scoped bookmark instead of the row ID.
    val playbackKey: String
        get() = "${fileIdentity ?: path}:$timestamp:$size:$duration"
}
