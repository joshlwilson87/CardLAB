package com.cardlab.android

import java.io.IOException

/** Only the numeric status may cross into persistent/UI diagnostics. No response body,
 * signed URL, headers, source URI or exception message is retained here. */
internal class CompanionSourceFailure(val code: Int) : IOException("Companion acquisition failed") {
    fun safeDetail(): String = when (code) {
        in 100..599 -> "Audio source returned HTTP $code."
        2 -> "Audio source DNS lookup failed or was rejected."
        3 -> "Audio source connection timed out."
        4 -> "Audio source TLS verification failed."
        5 -> "Audio source or temporary file I/O failed."
        1 -> "Audio source validation failed."
        else -> "Audio Engine acquisition failed without a diagnostic code."
    }
}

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
    if (failureStage == AudioStage.VERIFYING && http == 403 && playlist != null) {
        return "Yoto saved the playlist but denied the verification request (HTTP 403). Reauthorize playlist access in Settings, then resume this job. Existing uploaded tracks and the saved playlist will be reused."
    }
    return "$operation HTTP $http."
}
