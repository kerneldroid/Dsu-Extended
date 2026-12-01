package com.dsu.extended.util

import android.app.Application
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import com.dsu.extended.BuildConfig

/**
 * Check if app was signed using original author's keystore.
 *
 * Update feature should fetch only updates from builds
 * signed with the same keystore as build author.
 */
fun Application.isBuildSignedByAuthor(): Boolean {
    val signatures = getSignatures(this.packageManager, packageName) ?: return false
    val authorDigest = BuildConfig.AUTHOR_SIGN_DIGEST
    return signatures.any { digest -> digest != null && digest.equals(authorDigest, ignoreCase = true) }
}

private fun getSignatures(pm: PackageManager, packageName: String): List<String?>? {
    val signingInfo = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            ).signingInfo
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        }
    }.getOrNull() ?: return null

    val signers = if (signingInfo.hasMultipleSigners()) {
        signingInfo.apkContentsSigners
    } else {
        signingInfo.signingCertificateHistory
    }
    return signers?.let(::signatureDigest)
}

private fun signatureDigest(sig: Signature): String? {
    val signature = sig.toByteArray()
    return try {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(signature)
        digest.joinToString("") { "%02x".format(it) }
    } catch (_: NoSuchAlgorithmException) {
        null
    }
}

private fun signatureDigest(sigList: Array<Signature>): List<String?> {
    return sigList.map { s -> signatureDigest(s) }
}
