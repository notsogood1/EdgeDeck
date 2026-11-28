package com.edgedeck.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Build
import com.edgedeck.domain.ApkFacts
import com.edgedeck.domain.InstalledApp
import com.edgedeck.domain.InstalledSigningFacts
import java.io.File

/** Reads package name, version and signing certificates of the running app and of downloaded APKs. */
class ApkInspector(context: Context) {

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager

    fun installedApp(): InstalledApp {
        val info = installedInfo(0)
        return InstalledApp(
            packageName = appContext.packageName,
            versionName = info.versionName.orEmpty(),
            versionCode = info.longVersionCode,
        )
    }

    fun installedSigning(): InstalledSigningFacts {
        val info = installedInfo(PackageManager.GET_SIGNING_CERTIFICATES)
        return InstalledSigningFacts(
            packageName = appContext.packageName,
            versionCode = info.longVersionCode,
            currentSignersSha256 = info.signingInfo.currentSigners(),
        )
    }

    /** Null if [file] is not a parseable APK. */
    fun inspectArchive(file: File): ApkFacts? {
        val info: PackageInfo = archiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES) ?: return null
        val signing = info.signingInfo
        return ApkFacts(
            packageName = info.packageName ?: return null,
            versionCode = info.longVersionCode,
            versionName = info.versionName,
            currentSignersSha256 = signing.currentSigners(),
            signerHistorySha256 = signing.history(),
        )
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageInfo(appContext.packageName, flags)
        }

    @Suppress("DEPRECATION")
    private fun archiveInfo(path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageArchiveInfo(path, flags)
        }

    private fun SigningInfo?.currentSigners(): Set<String> =
        this?.apkContentsSigners.orEmpty().map { Sha256.of(it.toByteArray()) }.toSet()

    private fun SigningInfo?.history(): List<String> {
        if (this == null || hasMultipleSigners()) return emptyList()
        return signingCertificateHistory.orEmpty().map { Sha256.of(it.toByteArray()) }
    }
}
