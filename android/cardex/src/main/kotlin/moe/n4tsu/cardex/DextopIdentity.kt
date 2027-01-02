package moe.n4tsu.cardex

import moe.n4tsu.vdex.protocol.VdexProtocol

/** Pins each Vdex distribution's identity to its own certificates. No cross-package fallback. */
internal object DextopIdentity {
    fun matches(packageName: String, hashes: Set<String>, multipleSigners: Boolean = false): Boolean =
        VdexProtocol.matchesAppIdentity(packageName, hashes, multipleSigners)
}
