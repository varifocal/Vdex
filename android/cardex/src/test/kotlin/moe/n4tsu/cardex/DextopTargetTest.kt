package moe.n4tsu.cardex

import moe.n4tsu.vdex.protocol.VdexProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DextopTargetTest {
    private val play = VdexProtocol.APP_PACKAGE_PLAY
    private val github = VdexProtocol.APP_PACKAGE_GITHUB

    @Test fun supportsEachDistribution() {
        for (target in listOf(play, github)) {
            assertEquals(target, DextopTarget.choose({ it == target }, { it == target }))
        }
    }

    @Test fun prefersPlayButFallsBackToWorkingRelay() {
        assertEquals(play, DextopTarget.choose({ true }, { true }))
        assertEquals(github, DextopTarget.choose({ true }, { it == github }))
    }

    @Test fun distinguishesMissingAppFromOldAppWithoutRelay() {
        assertNull(DextopTarget.choose({ false }, { true }))
        assertEquals(play, DextopTarget.choose({ it == play }, { false }))
    }
}
