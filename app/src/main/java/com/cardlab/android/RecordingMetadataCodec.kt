package com.cardlab.android

import org.json.JSONObject

internal fun JSONObject.recordingText(name: String) = opt(name) as? String

internal fun JSONObject.putRecordingDetails(candidate: AudioCandidate) {
    put("album", candidate.album)
    put("isrc", candidate.isrc)
    put("composer", candidate.composer)
    candidate.provenance?.let {
        put("provenance", JSONObject().put("source", it.source).put("permission", it.permission)
            .put("page", it.page).put("license", it.licenseUrl))
    }
}

internal fun JSONObject.recordingProvenance(): RecordingProvenance? = optJSONObject("provenance")?.let {
    RecordingProvenance(it.getString("source"), it.getString("permission"), it.recordingText("page"), it.recordingText("license"))
}
