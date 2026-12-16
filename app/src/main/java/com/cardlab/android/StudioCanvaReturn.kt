package com.cardlab.android

import android.content.Intent
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

internal fun canvaNonce(): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

internal fun isCanvaReturnHint(intent: Intent): Boolean =
    intent.action == Intent.ACTION_VIEW && intent.dataString == "com.cardlab.android://studio-canva"

internal data class StudioCanvaReturn(
    val id: String,
    val attempt: String,
    val projectId: String,
    val back: Boolean,
    val designId: String,
    val profile: String,
    val expires: Long
) {
    fun isCurrent(profile: String, now: Long): Boolean = this.profile == profile && expires > now

    fun matches(design: StudioDesign, back: Boolean): Boolean =
        projectId == design.id && this.back == back && design.canvaId(back) == designId

    fun accepts(status: CanvaGateway.ReturnStatus): Boolean =
        status.ready && status.projectId == projectId && status.back == back && status.designId == designId

    fun encode(): String = JSONObject()
        .put("id", id).put("attempt", attempt).put("projectId", projectId)
        .put("back", back).put("designId", designId).put("profile", profile).put("expires", expires)
        .toString()

    companion object {
        fun decode(value: String): StudioCanvaReturn = JSONObject(value).let {
            StudioCanvaReturn(it.getString("id"), it.getString("attempt"), it.getString("projectId"),
                it.getBoolean("back"), it.getString("designId"), it.getString("profile"), it.getLong("expires"))
        }
    }
}
