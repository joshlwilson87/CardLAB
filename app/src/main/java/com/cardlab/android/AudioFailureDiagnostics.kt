package com.cardlab.android

import java.io.IOException

/** Only the numeric status may cross into persistent/UI diagnostics. No response body,
 * signed URL, headers, source URI or exception message is retained here. */
internal class YotoHttpFailure(val status: Int) : IOException("Yoto HTTP $status")

internal fun requireYotoSuccess(status: Int) {
    if (status !in 200..299) throw YotoHttpFailure(status)
}

internal fun AudioJob.safeFailureDetail(): String? {
    failureLimit?.let { return it.message + " Edit the playlist or choose shorter recordings before creating a new job." }
    val operation = when (failureStage) {
        AudioStage.ACQUIRING -> "Reading the selected audio failed."
        AudioStage.PREPARING -> "Audio inspection or conversion failed."
        AudioStage.UPLOADING -> "Audio upload failed."
        AudioStage.TRANSCODING -> "Yoto audio processing failed or timed out."
        AudioStage.PUBLISHING -> "Playlist or artwork submission failed."
        AudioStage.VERIFYING -> "Checking the saved playlist failed."
        AudioStage.CLEANING -> "Local working-file cleanup failed."
        else -> return null
    }
    val http = failureHttpStatus ?: return operation
    return "$operation HTTP $http."
}
