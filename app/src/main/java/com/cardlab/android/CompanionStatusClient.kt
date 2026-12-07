package com.cardlab.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import com.cardlab.audioengine.ICompanionStatus

/** Explicit, fail-closed status endpoint discovery. No acquisition capability. */
internal object CompanionStatusClient {
    private val component = ComponentName(
        CompanionIdentity.PACKAGE,
        "com.sanshiro.sealEx.companion.CompanionStatusService"
    )

    @Suppress("DEPRECATION")
    fun verifiedIntent(context: Context, expectedSigners: Set<String>): Intent? = runCatching {
        if (!CompanionIdentity.isTrusted(context, expectedSigners)) return null
        val pm = context.packageManager
        val service = pm.getServiceInfo(component, 0)
        val permission = pm.getPermissionInfo(CompanionIdentity.PERMISSION, 0)
        if (service.packageName != component.packageName ||
            service.name != component.className ||
            !service.enabled || !service.applicationInfo.enabled || !service.exported ||
            service.permission != CompanionIdentity.PERMISSION ||
            permission.packageName != component.packageName ||
            permission.protection != PermissionInfo.PROTECTION_SIGNATURE ||
            pm.checkPermission(CompanionIdentity.PERMISSION, context.packageName) != PackageManager.PERMISSION_GRANTED
        ) return null
        Intent().setComponent(component)
    }.getOrNull()

    fun compatibleProtocol(version: Int): Boolean = version == 1 || version == 2

    /** Invoke off the main thread; caller owns binding lifecycle. */
    fun readStatus(context: Context, expectedSigners: Set<String>, endpoint: ICompanionStatus): Boolean? =
        runCatching {
            if (verifiedIntent(context, expectedSigners) == null) return null
            if (!compatibleProtocol(endpoint.protocolVersion())) return null
            endpoint.supportsAudioImport()
        }.getOrNull()
}
