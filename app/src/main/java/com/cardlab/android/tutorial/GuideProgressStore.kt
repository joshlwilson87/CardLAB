package com.cardlab.android.tutorial

import android.content.Context

/** Stores only guide identifiers and progress, and opaque local job identifiers, never playlist links or credentials. */
class GuideProgressStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("guided_tutorials", Context.MODE_PRIVATE)

    fun save(progress: GuideProgress, jobId: String? = null, playlistId: String? = null, attemptId: String? = null) {
        val prefix = progress.guideId + "."
        prefs.edit()
            .putInt(prefix + "version", progress.version)
            .putString(prefix + "step", progress.stepId)
            .putString(prefix + "status", progress.status.name)
            .putString(prefix + "job", jobId)
            .putString(prefix + "playlist", playlistId)
            .putString(prefix + "attempt", attemptId)
            .apply()
    }

    fun load(definition: GuideDefinition): GuideProgress? {
        val prefix = definition.id + "."
        val saved = runCatching {
            GuideProgress(definition.id, prefs.getInt(prefix + "version", 0),
                prefs.getString(prefix + "step", null),
                GuideStatus.valueOf(prefs.getString(prefix + "status", null) ?: return null))
        }.getOrNull() ?: return null
        val controller = GuideController(definition)
        return if (controller.restore(saved)) controller.progress else null
    }

    fun loadJobId(guideId: String): String? = prefs.getString(guideId + ".job", null)

    fun loadPlaylistId(guideId: String): String? = prefs.getString(guideId + ".playlist", null)

    fun loadAttemptId(guideId: String): String? = prefs.getString(guideId + ".attempt", null)
        ?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }

    fun clear(guideId: String) {
        val prefix = guideId + "."
        prefs.edit().remove(prefix + "version").remove(prefix + "step")
            .remove(prefix + "status").remove(prefix + "job").remove(prefix + "playlist")
            .remove(prefix + "attempt").apply()
    }
}
