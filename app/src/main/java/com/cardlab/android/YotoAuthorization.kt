package com.cardlab.android

internal object YotoAuthorization {
    const val MANAGE = "user:content:manage"
    const val VIEW = "user:content:view"
    // Creating content and subsequently reading its saved chapters require separate scopes.
    const val MANAGE_REQUEST = "openid user:content:manage user:content:view offline_access"
    const val LIBRARY_REQUEST = "user:content:view offline_access"

    // AppAuth keeps the explicitly returned token scope, or the preceding grant when it is omitted.
    // OIDC identity is separately established by the authenticated UserInfo response.
    fun canManage(effectiveScope: String?): Boolean =
        effectiveScope.orEmpty().split(Regex("\\s+")).contains(MANAGE)
}

internal class YotoAccessException(message: String) : IllegalStateException(message)
