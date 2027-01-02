package moe.n4tsu.vdex.protocol

/**
 * Canonical package IDs, component class names, and release signing-certificate
 * SHA-256 pins shared across `:app`, `:cardex`, and `:cardexdriving`.
 */
object VdexProtocol {
    const val APP_PACKAGE_PLAY = "com.varifocal.vdex.play"
    const val APP_PACKAGE_GITHUB = "com.varifocal.vdex"

    /** Ordered preference when a Car Companion chooses an installed Vdex host. */
    val APP_PACKAGES: List<String> = listOf(
        APP_PACKAGE_PLAY,
        APP_PACKAGE_GITHUB,
    )

    const val COMPANION_PACKAGE_PARKING = "moe.n4tsu.dextop.cardex"
    const val COMPANION_PACKAGE_DRIVING = "moe.n4tsu.dextop.cardex.driving"

    val COMPANION_PACKAGES: Set<String> = setOf(
        COMPANION_PACKAGE_PARKING,
        COMPANION_PACKAGE_DRIVING,
    )

    /** Component class names remain in the original namespace regardless of applicationId. */
    const val RELAY_SERVICE_CLASS = "moe.n4tsu.dextop.CardexRelayService"
    const val MAIN_ACTIVITY_CLASS = "moe.n4tsu.dextop.MainActivity"

    /** Official release SHA-256 certificate pins per Vdex host distribution. */
    val TRUSTED_APP_CERTIFICATES: Map<String, Set<String>> = mapOf(
        APP_PACKAGE_PLAY to setOf(
            // Play Console certificates: deployment, hybrid classical, hybrid PQC.
            "70cac562ae9cb8085c707624ff259a43ae9cb03d4c4d2d26527de813a48810a9",
            "9433ec4195c7490a49544bac71bbbc8e76be91acb1d1754206d36ca82b31c5c1",
            "bc022ef55ee45c64cffbea6178aed34c74f085e1714cee31e7efae41f056604e",
        ),
        APP_PACKAGE_GITHUB to setOf(
            // Signed GitHub-distribution Vdex release certificate.
            "847833703f59daa31c28705ae694f1ceb11b6d0d4d1e93a5997c01a5303c34c5",
        ),
    )

    /** Official release SHA-256 certificate pins for Car Companion APKs. */
    val TRUSTED_COMPANION_CERTIFICATES: Set<String> = setOf(
        "847833703f59daa31c28705ae694f1ceb11b6d0d4d1e93a5997c01a5303c34c5",
        // Parking: Play v3.0, plus v3.2 hybrid classical and PQC for API 37+.
        "44b5a3b12a4245869c67f79a65a3b01bceb48e89f89886e754d137276262e6d5",
        "8cdc6ff6932c1cbb6c0ada774f1e7657a0dca24c7075ac712761bfb917a0caff",
        "1e590ff0261b6bbfee9d5796462c61f6feff4a5aa0bc3be6582081caa2614b98",
        // Driving: Play v3.0, plus v3.2 hybrid classical and PQC for API 37+.
        "8f232a21b091ac6ddc64298f845116a0ef8fe862f2911f970964d31387a1cbea",
        "93cb924b9cbca2c2d3b2c26b3c8aba841c3586e1051156950adf69a8a48d59a3",
        "b0383a2153e333f42d426dbeb43253e591a8d91cc18c24aed6b00d290e968bac",
    )

    fun matchesAppIdentity(
        packageName: String,
        hashes: Set<String>,
        multipleSigners: Boolean = false,
    ): Boolean {
        val trusted = TRUSTED_APP_CERTIFICATES[packageName] ?: return false
        if (hashes.isEmpty()) return false
        return if (multipleSigners) {
            hashes.all { it.lowercase() in trusted }
        } else {
            hashes.any { it.lowercase() in trusted }
        }
    }

    fun matchesCompanionIdentity(
        packages: Set<String>,
        certificateSha256: Set<String>,
    ): Boolean = packages.any { it in COMPANION_PACKAGES } &&
        certificateSha256.any { it.lowercase() in TRUSTED_COMPANION_CERTIFICATES }
}
