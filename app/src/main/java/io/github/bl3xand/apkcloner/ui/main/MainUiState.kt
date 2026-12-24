package io.github.bl3xand.apkcloner.ui.main

import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.data.CloneInfo
import kotlinx.coroutines.flow.update

data class MainUiState(
    val hasFileAccess: Boolean = false,
    val canInstall: Boolean = false,
    val loading: Boolean = false,
    val apps: List<ApkSource> = emptyList(),
    val clones: List<CloneInfo> = emptyList(),
    /** Installed apps that consist of more than one APK. */
    val splitApps: List<ApkSource> = emptyList(),
    /** Package of the clone currently being rebuilt for an update. */
    val updatingClone: String? = null,
    /** Package of the clone currently being uninstalled (its card shows its own progress). */
    val uninstallingClone: String? = null,
    /** How many installed clones are behind their original, whatever the search shows. */
    val outdatedClones: Int = 0,
    /** Batch selection on the Installed/Clones lists: checkboxes instead of opening rows. */
    val batchSelecting: Boolean = false,
    val batchSelected: Set<String> = emptySet(),
    /** A batch clone/export queue is running; [batchStatus] says where it is ("2/5 Name"). */
    val batchRunning: Boolean = false,
    val batchStatus: String? = null,
    /** 0..100 while rebuilding/restoring a clone; carried in state so StateFlow emits updates. */
    val rebuildPercent: Int? = null,
) {
    val permissionsGranted: Boolean get() = hasFileAccess && canInstall
}
