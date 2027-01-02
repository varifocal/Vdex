package moe.n4tsu.cardex

import moe.n4tsu.vdex.protocol.VdexProtocol
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DextopIdentityTest {
    private val play = VdexProtocol.APP_PACKAGE_PLAY
    private val github = VdexProtocol.APP_PACKAGE_GITHUB
    private val deployment = "70cac562ae9cb8085c707624ff259a43ae9cb03d4c4d2d26527de813a48810a9"
    private val classical = "9433ec4195c7490a49544bac71bbbc8e76be91acb1d1754206d36ca82b31c5c1"
    private val pqc = "bc022ef55ee45c64cffbea6178aed34c74f085e1714cee31e7efae41f056604e"
    private val release = "847833703f59daa31c28705ae694f1ceb11b6d0d4d1e93a5997c01a5303c34c5"

    @Test fun acceptsProvidedPlayCertificatesAndGithubRelease() {
        for (hash in listOf(deployment, classical, pqc)) {
            assertTrue(DextopIdentity.matches(play, setOf(hash.uppercase())))
        }
        assertTrue(DextopIdentity.matches(github, setOf(release)))
    }

    @Test fun rejectsWrongPackageLegacyPackageOrSigner() {
        assertFalse(DextopIdentity.matches(play, setOf(release)))
        assertFalse(DextopIdentity.matches(github, setOf(deployment)))
        assertFalse(DextopIdentity.matches("moe.n4tsu.gpdextop", setOf(deployment)))
        assertFalse(DextopIdentity.matches("moe.n4tsu.dextop", setOf(release)))
        assertFalse(DextopIdentity.matches("$play.fake", setOf(deployment)))
        assertFalse(DextopIdentity.matches(play, setOf("00")))
        assertFalse(DextopIdentity.matches(play, emptySet()))
    }

    @Test fun allowsVerifiedRotationButRejectsUnknownAdditionalSigner() {
        assertTrue(DextopIdentity.matches(play, setOf(deployment, "new-rotated-signer")))
        assertFalse(DextopIdentity.matches(play, setOf(deployment, "unknown"), multipleSigners = true))
        assertTrue(DextopIdentity.matches(play, setOf(deployment, classical), multipleSigners = true))
    }
}
