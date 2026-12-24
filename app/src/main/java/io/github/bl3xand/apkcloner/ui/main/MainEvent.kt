package io.github.bl3xand.apkcloner.ui.main

import androidx.annotation.StringRes
import io.github.bl3xand.apkcloner.data.ApkSource

sealed interface MainEvent {
    data class SourceReady(val source: ApkSource) : MainEvent
    data object SplitSourceReady : MainEvent
    data object FilesReceived : MainEvent
    data class Message(@StringRes val text: Int, val argument: String = "") : MainEvent

    /** A single .apk in the cache, ready for the share sheet; [note] says how it was signed. */
    data class ShareApk(val path: String, val label: String, @StringRes val note: Int) : MainEvent

    /** A picked APK file copied into the cache, ready for the analyzer sheet. */
    data class AnalyzeFile(val path: String, val name: String) : MainEvent
}
