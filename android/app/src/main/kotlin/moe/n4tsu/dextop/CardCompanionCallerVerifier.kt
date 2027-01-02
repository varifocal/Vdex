package moe.n4tsu.dextop

import android.content.Context
import android.content.pm.PackageManager
import moe.n4tsu.vdex.protocol.VdexProtocol
import java.security.MessageDigest

/** Verifies official Car Companion callers without requiring both apps to share one signer. */
internal object CardCompanionCallerVerifier {
    fun isTrusted(context: Context, uid: Int): Boolean {
        if (uid < 0) return false
        val packages = context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        val companionPackage = VdexProtocol.COMPANION_PACKAGES.firstOrNull { it in packages } ?: return false
        if (BuildConfig.DEBUG) return true

        val info = runCatching {
            context.packageManager.getPackageInfo(
                companionPackage,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }.getOrNull() ?: return false
        if (info.applicationInfo?.uid != uid) return false

        val signingInfo = info.signingInfo ?: return false
        val certificates = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }
        return matchesOfficialIdentity(
            packages,
            certificates.mapTo(mutableSetOf()) { it.toByteArray().sha256() },
        )
    }

    internal fun matchesOfficialIdentity(
        packages: Set<String>,
        certificateSha256: Set<String>,
    ): Boolean = VdexProtocol.matchesCompanionIdentity(packages, certificateSha256)

    private fun ByteArray.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(this)
            .joinToString("") { byte -> "%02x".format(byte) }
}
