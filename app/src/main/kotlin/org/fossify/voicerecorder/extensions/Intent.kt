package org.fossify.voicerecorder.extensions

import android.content.Intent
import org.fossify.voicerecorder.helpers.RECORDING_NAME

fun Intent.putRecordingName(name: String): Intent = apply { putExtra(RECORDING_NAME, name) }

fun Intent.getRecordingName(): String? = getStringExtra(RECORDING_NAME)
