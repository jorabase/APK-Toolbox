package io.github.bl3xand.apkcloner.ui.apps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.data.AppStats
import io.github.bl3xand.apkcloner.ui.toast

/** Safe, non-root utility helpers for installed apps and clones. */
object AppActions {

    fun openApp(context: Context, packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            context.toast(context.getString(R.string.app_no_launcher))
            return
        }
        runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            context.toast(context.getString(R.string.app_no_launcher))
        }
    }

    fun openSystemAppInfo(context: Context, packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { context.toast(it.message ?: context.getString(R.string.app_no_launcher)) }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val ok = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return@runCatching false
            manager.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        }.getOrDefault(false)
        if (ok) context.toast(context.getString(R.string.copied_to_clipboard, text))
    }

    /** Formats storage size and best available timestamp ("Last used" or "Updated"). */
    fun formatStorageMeta(context: Context, app: ApkSource): String? {
        val parts = ArrayList<String>(2)
        if (app.apkSizeBytes > 0L) parts += AppStats.formatBytes(app.apkSizeBytes)
        val ts = AppStats.bestTimestamp(app.lastUsedTime, app.lastUpdateTime)
        if (ts > 0L) {
            val relative = DateUtils.getRelativeTimeSpanString(
                ts,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE,
            ).toString()
            val res = if (AppStats.isLastUsed(app.lastUsedTime)) R.string.app_last_used else R.string.app_last_updated
            parts += context.getString(res, relative)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
