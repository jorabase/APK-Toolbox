package io.github.bl3xand.apkcloner.sources.ui

import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as MaterialR
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.sources.core.formatBytes
import io.github.bl3xand.apkcloner.sources.core.formatDownloadSize
import io.github.bl3xand.apkcloner.sources.data.DownloadHistory
import io.github.bl3xand.apkcloner.sources.data.DownloadOutcome
import io.github.bl3xand.apkcloner.sources.data.DownloadRecord
import io.github.bl3xand.apkcloner.sources.data.DownloadState
import io.github.bl3xand.apkcloner.ui.Spacing
import io.github.bl3xand.apkcloner.ui.add
import io.github.bl3xand.apkcloner.ui.addDivider
import io.github.bl3xand.apkcloner.ui.addHeading
import io.github.bl3xand.apkcloner.ui.column
import io.github.bl3xand.apkcloner.ui.dp
import io.github.bl3xand.apkcloner.ui.label
import io.github.bl3xand.apkcloner.ui.outlinedButton
import io.github.bl3xand.apkcloner.ui.show
import io.github.bl3xand.apkcloner.ui.showSheet
import io.github.bl3xand.apkcloner.ui.textButton
import io.github.bl3xand.apkcloner.ui.toast
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The download manager: what is downloading now (progress, sampled speed, time left, pause
 * and cancel) and what finished, paused or was cancelled before (kept across restarts, with
 * resume for the waiting ones and install for a kept APK). Shown in the same sheet as every
 * other Sources dialog, rebuilt as progress reports arrive.
 */
fun AppCompatActivity.showDownloadsSheet(viewModel: SourcesViewModel) {
    DownloadHistory.load(this)
    val content = column(Spacing.SHEET)
    var job: Job? = null
    showSheet(
        getString(R.string.downloads_title),
        content = content,
        positive = getString(R.string.downloads_close),
        onDismiss = { job?.cancel() },
    )
    job = lifecycleScope.launch {
        combine(viewModel.repo.downloads, DownloadHistory.records) { active, history -> active to history }
            .collect { (active, history) -> renderDownloads(content, viewModel, active, history) }
    }
}

private fun AppCompatActivity.renderDownloads(
    content: LinearLayout,
    viewModel: SourcesViewModel,
    active: Map<String, DownloadState>,
    history: List<DownloadRecord>,
) {
    content.removeAllViews()
    // A paused/cancelled record whose app is downloading again is the same download, live.
    val waiting = history.filter { it.outcome != DownloadOutcome.COMPLETED && it.appId !in active }
    val finished = history.filter { it.outcome == DownloadOutcome.COMPLETED }

    if (active.isEmpty() && waiting.isEmpty() && finished.isEmpty()) {
        content.add(label(getString(R.string.downloads_empty), colorAttr = MaterialR.attr.colorOnSurfaceVariant))
        return
    }

    if (active.isNotEmpty() || waiting.isNotEmpty()) {
        content.addHeading(getString(R.string.downloads_active), afterDivider = false)
        active.entries.sortedBy { it.value.startedAtMs }.forEach { (id, state) ->
            content.add(activeRow(viewModel, id, state), topMargin = Spacing.BLOCK)
        }
        waiting.forEach { record ->
            content.add(waitingRow(viewModel, record), topMargin = Spacing.BLOCK)
        }
        // What pause really does here, said where the button is.
        content.add(
            label(getString(R.string.downloads_pause_note), colorAttr = MaterialR.attr.colorOnSurfaceVariant),
            topMargin = Spacing.BLOCK,
        )
    }

    if (finished.isNotEmpty()) {
        if (active.isNotEmpty() || waiting.isNotEmpty()) content.addDivider()
        content.addHeading(getString(R.string.downloads_history), afterDivider = active.isNotEmpty() || waiting.isNotEmpty())
        finished.forEach { record ->
            content.add(finishedRow(record), topMargin = Spacing.BLOCK)
        }
        content.add(
            textButton(getString(R.string.downloads_clear_finished)) { DownloadHistory.clearFinished(this) },
            topMargin = 4,
        )
    }
}

private fun AppCompatActivity.activeRow(viewModel: SourcesViewModel, id: String, state: DownloadState): LinearLayout {
    val name = state.name ?: viewModel.repo.entry(id)?.app?.finalName ?: id
    return column().apply {
        add(label(name, MaterialR.attr.textAppearanceTitleMedium))
        val bar = LinearProgressIndicator(context)
        add(bar, topMargin = 8)
        bar.show(busy = true, percent = state.progress.takeIf { it >= 0.0 })
        val detail = when {
            state.progress < 0.0 -> getString(R.string.downloads_installing)
            state.progress >= 100.0 -> getString(R.string.downloads_preparing)
            else -> listOfNotNull(
                getString(R.string.downloads_percent, state.progress.toInt().coerceIn(0, 100)),
                formatDownloadSize(state.receivedBytes, state.totalBytes),
                state.speedBytesPerSec?.takeIf { it > 0 }?.let {
                    getString(R.string.downloads_speed, formatBytes(it))
                },
                etaText(state),
            ).joinToString(" · ")
        }
        add(label(detail, colorAttr = MaterialR.attr.colorOnSurfaceVariant), topMargin = 4)
        if (state.progress >= 0.0 && state.progress < 100.0) {
            add(buttonRow(
                outlinedButton(getString(R.string.downloads_pause)) { viewModel.installer.pauseDownload(id) },
                outlinedButton(getString(R.string.downloads_cancel)) { viewModel.installer.cancelDownload(id) },
            ), topMargin = 8)
        }
    }
}

private fun AppCompatActivity.waitingRow(viewModel: SourcesViewModel, record: DownloadRecord): LinearLayout =
    column().apply {
        add(label(record.name, MaterialR.attr.textAppearanceTitleMedium))
        val status = getString(
            if (record.outcome == DownloadOutcome.PAUSED) R.string.downloads_paused else R.string.downloads_cancelled,
        )
        val detail = listOf(status, formatBytes(record.sizeBytes), timeText(record.atMs)).joinToString(" · ")
        add(label(detail, colorAttr = MaterialR.attr.colorOnSurfaceVariant), topMargin = 4)
        // Resuming downloads the tracked app again; a record whose app was removed has
        // nothing to resume, only the record to clear.
        val buttons = ArrayList<com.google.android.material.button.MaterialButton>()
        if (viewModel.repo.entry(record.appId) != null) {
            buttons.add(outlinedButton(getString(R.string.downloads_resume)) { viewModel.resumeDownload(record.appId) })
        }
        buttons.add(outlinedButton(getString(R.string.downloads_remove_record)) {
            DownloadHistory.remove(this@waitingRow, record.appId, record.atMs)
        })
        add(buttonRow(*buttons.toTypedArray()), topMargin = 8)
    }

private fun AppCompatActivity.finishedRow(record: DownloadRecord): LinearLayout = column().apply {
    add(label(record.name, MaterialR.attr.textAppearanceTitleMedium))
    val detail = listOf(
        getString(R.string.downloads_completed), formatBytes(record.sizeBytes), timeText(record.atMs),
    ).joinToString(" · ")
    add(label(detail, colorAttr = MaterialR.attr.colorOnSurfaceVariant), topMargin = 4)
    val file = record.filePath?.let(::File)?.takeIf { it.isFile }
    val buttons = ArrayList<com.google.android.material.button.MaterialButton>()
    // Only a kept APK the file provider can hand out gets an Install button; a release file
    // in the public Downloads folder is opened from there, as before.
    if (file != null && file.name.endsWith(".apk", ignoreCase = true) && canServe(file)) {
        buttons.add(outlinedButton(getString(R.string.downloads_install)) { installKept(file) })
    }
    buttons.add(outlinedButton(getString(R.string.downloads_remove_record)) {
        DownloadHistory.remove(this@finishedRow, record.appId, record.atMs)
    })
    add(buttonRow(*buttons.toTypedArray()), topMargin = 8)
}

/** Buttons side by side, each as wide as the others. */
private fun buttonRow(vararg buttons: com.google.android.material.button.MaterialButton): LinearLayout =
    LinearLayout(buttons.first().context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        buttons.forEachIndexed { index, button ->
            addView(
                button,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = context.dp(8)
                },
            )
        }
    }

/** Time left at the sampled speed, or null while either number is unknown. */
private fun AppCompatActivity.etaText(state: DownloadState): String? {
    val speed = state.speedBytesPerSec?.takeIf { it > 0 } ?: return null
    val total = state.totalBytes ?: return null
    val received = state.receivedBytes ?: return null
    val remaining = total - received
    if (remaining <= 0) return null
    val seconds = remaining / speed
    val value = when {
        seconds < 60 -> getString(R.string.downloads_duration_seconds, seconds)
        seconds < 3600 -> getString(R.string.downloads_duration_minutes, seconds / 60, seconds % 60)
        else -> getString(R.string.downloads_duration_hours, seconds / 3600, (seconds % 3600) / 60)
    }
    return getString(R.string.downloads_eta, value)
}

private fun timeText(atMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(atMs))

/** Whether the sources file provider covers [file] (its cache folders, not Downloads). */
private fun AppCompatActivity.canServe(file: File): Boolean = runCatching {
    FileProvider.getUriForFile(this, "$packageName.sources", file)
}.isSuccess

private fun AppCompatActivity.installKept(file: File) {
    if (!file.isFile) {
        toast(getString(R.string.downloads_file_gone))
        return
    }
    runCatching {
        val uri = FileProvider.getUriForFile(this, "$packageName.sources", file)
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }.onFailure { toast(getString(R.string.downloads_file_gone)) }
}
