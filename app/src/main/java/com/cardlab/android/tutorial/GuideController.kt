package com.cardlab.android.tutorial

/** Stable identifiers are independent of display text and screen coordinates. */
enum class GuideStepKind { ACTION, INPUT, EXTERNAL, WAIT, INFORMATION }

data class GuideStep(
    val id: String,
    val instruction: String,
    val kind: GuideStepKind,
    val target: String? = null,
    val completionEvent: String,
    val optional: Boolean = false,
    val skipWhenFact: String? = null
) {
    init {
        require(id.isNotBlank() && instruction.isNotBlank() && completionEvent.isNotBlank())
        require(kind !in setOf(GuideStepKind.ACTION, GuideStepKind.INPUT) || !target.isNullOrBlank())
    }
}

data class GuideDefinition(val id: String, val version: Int, val steps: List<GuideStep>) {
    init {
        require(id.isNotBlank() && version > 0 && steps.isNotEmpty())
        require(steps.map { it.id }.distinct().size == steps.size)
    }
}

enum class GuideStatus { ACTIVE, PAUSED, COMPLETED }

data class GuideProgress(
    val guideId: String,
    val version: Int,
    val stepId: String?,
    val status: GuideStatus
)

/** Pure progression logic. Callers supply current facts and verified workflow events.
 * No navigation, network requests or destructive operations are performed here.
 */
class GuideController(private val definition: GuideDefinition) {
    var progress: GuideProgress? = null
        private set

    val currentStep: GuideStep?
        get() = progress?.takeIf { it.status != GuideStatus.COMPLETED }
            ?.let { p -> definition.steps.firstOrNull { it.id == p.stepId } }

    fun start(facts: Set<String> = emptySet()) {
        advanceFrom(0, facts)
    }

    /** Restored sessions always require explicit user resumption. */
    fun restore(saved: GuideProgress): Boolean {
        if (saved.guideId != definition.id || saved.version != definition.version) return false
        if (saved.status == GuideStatus.COMPLETED) {
            if (saved.stepId != null) return false
            progress = saved
        } else {
            if (definition.steps.none { it.id == saved.stepId }) return false
            progress = saved.copy(status = GuideStatus.PAUSED)
        }
        return true
    }

    fun pause() {
        progress?.takeIf { it.status == GuideStatus.ACTIVE }?.let {
            progress = it.copy(status = GuideStatus.PAUSED)
        }
    }

    fun resume(facts: Set<String> = emptySet()) {
        if (progress?.status != GuideStatus.PAUSED) return
        val step = currentStep ?: return
        advanceFrom(definition.steps.indexOf(step), facts)
    }

    fun exit() { progress = null }

    /** The caller must bind the event to the step that initiated the operation.
     * Stale callbacks from a previous step must not advance the guide.
     */
    fun acceptEvent(stepId: String, event: String, facts: Set<String> = emptySet()): Boolean {
        val step = currentStep ?: return false
        if (progress?.status != GuideStatus.ACTIVE || step.id != stepId ||
            step.completionEvent != event) return false
        advanceFrom(definition.steps.indexOf(step) + 1, facts)
        return true
    }

    fun skipOptional(facts: Set<String> = emptySet()): Boolean {
        val step = currentStep ?: return false
        if (progress?.status != GuideStatus.ACTIVE || !step.optional) return false
        advanceFrom(definition.steps.indexOf(step) + 1, facts)
        return true
    }

    private fun advanceFrom(index: Int, facts: Set<String>) {
        val next = definition.steps.drop(index).firstOrNull {
            it.skipWhenFact == null || it.skipWhenFact !in facts
        }
        progress = GuideProgress(definition.id, definition.version, next?.id,
            if (next == null) GuideStatus.COMPLETED else GuideStatus.ACTIVE)
    }
}
