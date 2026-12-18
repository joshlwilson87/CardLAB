package com.cardlab.android.tutorial

import android.content.Context

/** Stores only guide identifiers and progress, never playlist links or account data. */
class GuideProgressStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("guided_tutorials", Context.MODE_PRIVATE)

    fun save(progress: GuideProgress) {
        val prefix = progress.guideId + "."
        prefs.edit()
            .putInt(prefix + "version", progress.version)
            .putString(prefix + "step", progress.stepId)
            .putString(prefix + "status", progress.status.name)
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

    fun clear(guideId: String) {
        val prefix = guideId + "."
        prefs.edit().remove(prefix + "version").remove(prefix + "step")
            .remove(prefix + "status").apply()
    }
}
