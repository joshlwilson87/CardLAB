package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class YotoAuthorizationTest {
    @Test fun managementGrantCanOmitOpenIdFromEffectiveApiScopes() {
        assertTrue(YotoAuthorization.canManage("user:icons:manage user:content:manage offline_access"))
        assertTrue(YotoAuthorization.canManage("openid\tuser:content:manage"))
    }

    @Test fun identityOnlyAndReadOnlyGrantsCannotManage() {
        assertFalse(YotoAuthorization.canManage("openid user:content:view offline_access"))
        assertFalse(YotoAuthorization.canManage("user:content:manage:other"))
        assertFalse(YotoAuthorization.canManage(null))
    }

    @Test fun requestsUseSeparateReadAndManagementPermissions() {
        assertTrue(YotoAuthorization.canManage(YotoAuthorization.MANAGE_REQUEST))
        assertTrue(YotoAuthorization.MANAGE_REQUEST.split(" ").contains("openid"))
        assertTrue(YotoAuthorization.MANAGE_REQUEST.split(" ").contains(YotoAuthorization.VIEW))
        assertFalse(YotoAuthorization.canManage(YotoAuthorization.LIBRARY_REQUEST))
    }
}
