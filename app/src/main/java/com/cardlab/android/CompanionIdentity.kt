package com.cardlab.android

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

/** Fail closed: no IPC or file grant until the installed companion identity is verified.
 * No trust in package name alone, debug certificates, or upstream SealEx signing keys.
 */
internal object CompanionIdentity {
    const val PACKAGE = "com.cardlab.audioengine"
    const val PERMISSION = "com.cardlab.audioengine.permission.IMPORT_AUDIO"

    fun trustedSigners(expected: Set<String>, actual: Set<String>): Boolean =
        expected.isNotEmpty() && expected.all { it.matches(Regex("[0-9a-f]{64}")) } &&
            expected == actual

    @Suppress("DEPRECATION")
    fun isTrusted(context: Context, expected: Set<String>): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
        val signers = requireNotNull(info.signingInfo).apkContentsSigners
        val actual = signers.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
        }.toSet()
        trustedSigners(expected, actual) &&
            context.packageManager.checkSignatures(context.packageName, PACKAGE) == PackageManager.SIGNATURE_MATCH
    }.getOrDefault(false)
}
