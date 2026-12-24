package io.github.bl3xand.apkcloner.install.methods

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import io.github.bl3xand.apkcloner.install.InstallReceiver
import io.github.bl3xand.apkcloner.log.AppLog
import java.io.File

object ApkInstaller {

    /** Hands the APKs (base plus splits) to the system installer as a single session. */
    /**
     * [background] marks sessions started without the app on screen: if the system insists on a
     * confirmation, it is offered as a notification instead of being launched directly.
     */
    fun install(context: Context, apks: List<File>, background: Boolean = false, label: String = ""): Int {
        require(apks.isNotEmpty()) { "No APK files to install" }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        // Lets the system skip the confirmation when updating a clone this app installed itself.
        // Anything else still gets the usual prompt.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        AppLog.info(
            "System installer: session $sessionId opened for ${label.ifBlank { apks.firstOrNull()?.name ?: "?" }} " +
                "(${apks.size} file(s), ${apks.sumOf { it.length() } / 1_048_576} MB, ${if (background) "background" else "foreground"})"
        )
        try {
            installer.openSession(sessionId).use { session ->
                val usedNames = HashSet<String>()
                for ((index, apk) in apks.withIndex()) {
                    val baseName = apk.name.ifBlank { "split_$index.apk" }
                    val writeName = if (usedNames.add(baseName)) baseName else "${index}_$baseName"
                    usedNames.add(writeName)
                    session.openWrite(writeName, 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                        session.fsync(out)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    Intent(context, InstallReceiver::class.java)
                        .putExtra(InstallReceiver.EXTRA_BACKGROUND, background)
                        .putExtra(InstallReceiver.EXTRA_LABEL, label),
                    flags,
                )
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            // A half-staged or uncommitted session would block the next install for the same package.
            AppLog.errorWithStack("System installer: staging session $sessionId failed", e)
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
        return sessionId
    }
}
