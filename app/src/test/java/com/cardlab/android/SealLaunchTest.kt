package com.cardlab.android

import org.junit.Assert.assertEquals
import org.junit.Test

class SealLaunchTest {
    @Test fun sealExIsDefaultAndSealIsFallback() {
        assertEquals(listOf("com.sanshiro.sealex", "com.junkfood.seal"), sealLaunchPackages(null))
    }

    @Test fun preferredSealPackageComesFirstWithoutDuplicates() {
        assertEquals(listOf("com.junkfood.seal", "com.sanshiro.sealex"),
            sealLaunchPackages("com.junkfood.seal/.ShareActivity"))
    }

    @Test fun otherShareRecipientIsNeverLaunchedAsSeal() {
        assertEquals(sealLaunchPackages(null), sealLaunchPackages("other.app/.ShareActivity"))
    }
}
