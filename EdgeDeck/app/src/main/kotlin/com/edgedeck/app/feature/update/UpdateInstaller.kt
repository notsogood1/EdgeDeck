package com.edgedeck.app.feature.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/** Hands a verified APK to the standard Android package installer (the user confirms the update there). */
object UpdateInstaller {
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** Matches the manifest provider authority "${applicationId}.updates". */
    fun authority(context: Context): String = "${context.packageName}.updates"

    fun canRequestInstalls(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Opens "Install unknown apps" for EdgeDeck. Returns an error message, or null on success. */
    fun openUnknownSourcesSettings(context: Context): String? {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        return start(context, intent, "Could not open the \"Install unknown apps\" setting.")
    }

    /** Launches the system installer for [apk]. Returns an error message, or null on success. */
    fun launchInstaller(context: Context, apk: File): String? {
        val uri = try {
            FileProvider.getUriForFile(context, authority(context), apk)
        } catch (e: IllegalArgumentException) {
            return "The APK is not in the shared updates folder: ${e.message}"
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return start(context, intent, "No package installer is available on this device.")
    }

    /** Opens a web page (the GitHub release) in the user's browser. */
    fun openUrl(context: Context, url: String): String? =
        start(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "No browser is available to open $url.")

    private fun start(context: Context, intent: Intent, failure: String): String? {
        if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            failure
        } catch (e: SecurityException) {
            "$failure (${e.message})"
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
