package moe.n4tsu.vdex.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VdexProtocolTest {
    @Test
    fun canonicalPackagesUseVdexApplicationIds() {
        assertEquals("com.varifocal.vdex.play", VdexProtocol.APP_PACKAGE_PLAY)
        assertEquals("com.varifocal.vdex", VdexProtocol.APP_PACKAGE_GITHUB)
        assertEquals(
            listOf("com.varifocal.vdex.play", "com.varifocal.vdex"),
            VdexProtocol.APP_PACKAGES,
        )
    }

    @Test
    fun rejectsLegacyDextopPackageIds() {
        val githubCert = "847833703f59daa31c28705ae694f1ceb11b6d0d4d1e93a5997c01a5303c34c5"
        val playCert = "70cac562ae9cb8085c707624ff259a43ae9cb03d4c4d2d26527de813a48810a9"
        assertFalse(VdexProtocol.matchesAppIdentity("moe.n4tsu.dextop", setOf(githubCert)))
        assertFalse(VdexProtocol.matchesAppIdentity("moe.n4tsu.gpdextop", setOf(playCert)))
        assertTrue(VdexProtocol.matchesAppIdentity(VdexProtocol.APP_PACKAGE_GITHUB, setOf(githubCert)))
        assertTrue(VdexProtocol.matchesAppIdentity(VdexProtocol.APP_PACKAGE_PLAY, setOf(playCert)))
    }

    @Test
    fun verifiesBothCompanionPackagesAndRejectsUnknownCallers() {
        val githubCert = "847833703f59daa31c28705ae694f1ceb11b6d0d4d1e93a5997c01a5303c34c5"
        assertTrue(
            VdexProtocol.matchesCompanionIdentity(
                setOf(VdexProtocol.COMPANION_PACKAGE_PARKING),
                setOf(githubCert),
            )
        )
        assertTrue(
            VdexProtocol.matchesCompanionIdentity(
                setOf(VdexProtocol.COMPANION_PACKAGE_DRIVING),
                setOf(githubCert),
            )
        )
        assertFalse(
            VdexProtocol.matchesCompanionIdentity(
                setOf("moe.n4tsu.dextop.cardex.fake"),
                setOf(githubCert),
            )
        )
    }
}
