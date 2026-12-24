package io.github.bl3xand.apkcloner.ui.apps

import android.graphics.Bitmap
import android.net.Uri
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.ClonePackages
import io.github.bl3xand.apkcloner.clone.build.ApkCloner
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.data.AppRepository
import io.github.bl3xand.apkcloner.data.CustomIcons
import io.github.bl3xand.apkcloner.data.IconStyles
import io.github.bl3xand.apkcloner.log.AppLog
import io.github.bl3xand.apkcloner.ui.main.MainEvent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Making a new clone: everything the clone sheet does, from picking the app to the result. */
class CloneController(
    private val scope: CoroutineScope,
    private val cloner: ApkCloner,
    private val repository: AppRepository,
    private val tempDir: File,
    private val output: ApkOutput,
    private val events: MutableSharedFlow<MainEvent>,
    private val setLoading: (Boolean) -> Unit,
    private val installedApps: () -> List<ApkSource>,
    private val filesDir: File? = null,
) {
    private val pickedApk = File(tempDir, "picked.apk")
    private val sheetOutput = File(tempDir, "clone")

    private val _state = MutableStateFlow<CloneState>(CloneState.Idle)
    val state: StateFlow<CloneState> = _state.asStateFlow()

    /** The source the clone sheet is currently configured for. */
    var selected: ApkSource? = null
        private set

    /** Permissions unticked for the clone being made; forgotten when another app is picked. */
    var removedPermissions: Set<String> = emptySet()

    /** Patches ticked for the clone being made; forgotten when another app is picked. */
    var patches: Set<String> = emptySet()

    /** The user's own picture for the clone's icon; forgotten when another app is picked. */
    var customIcon: Bitmap? = null

    /** The design behind [customIcon] when it was made in the icon creator, if any. */
    var customIconDesign: io.github.bl3xand.apkcloner.data.IconDesign? = null

    /** The mark style chosen for the clone's icon; the dot until another is picked. */
    var badgeStyle: BadgeStyle = BadgeStyle.DOT

    /**
     * Package and app name to offer for a new clone of [source]: `.clone` and "Clone", or the
     * first numbered variant that is not installed yet, so an app can be cloned more than once.
     */
    fun suggest(source: ApkSource): Pair<String, String> {
        val taken = installedApps().mapTo(HashSet()) { it.packageName }
        val (candidate, number) = ClonePackages.nextFree(source.packageName, taken)
        // A second or third clone is told apart by its number unless the user picks
        // another mark in the sheet.
        if (number > 1) badgeStyle = BadgeStyle.NUMBER
        return candidate to ClonePackages.label(source.label, number)
    }

    fun select(source: ApkSource) {
        if (_state.value is CloneState.Running) return
        selected = source
        removedPermissions = emptySet()
        patches = emptySet()
        customIcon = null
        customIconDesign = null
        badgeStyle = BadgeStyle.DOT
        _state.value = CloneState.Idle
        events.tryEmit(MainEvent.SourceReady(source))
    }

    /** An APK picked from storage instead of an installed app. */
    fun loadFile(uri: Uri) {
        scope.launch {
            setLoading(true)
            val source = withContext(Dispatchers.IO) {
                tempDir.mkdirs()
                runCatching { repository.fromUri(uri, pickedApk) }.getOrNull()
            }
            setLoading(false)
            if (source != null) {
                select(source)
            } else {
                AppLog.warn("The picked file is not an APK that can be cloned")
                pickedApk.delete()
                events.tryEmit(MainEvent.Message(R.string.error_invalid_apk))
            }
        }
    }

    fun start(newPackage: String, newLabel: String, badgeIcon: Boolean, patches: Set<String> = emptySet()) {
        val source = selected ?: return
        if (_state.value is CloneState.Running) return
        _state.value = CloneState.Running(0)
        scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                try {
                    AppLog.info("Cloning ${source.packageName} ${source.versionName.orEmpty()} as $newPackage (${source.apkPaths.size} files)")
                    if (removedPermissions.isNotEmpty()) AppLog.info("Clone is made without: ${removedPermissions.joinToString()}")
                    if (patches.isNotEmpty()) AppLog.info("Clone is made with patches: ${patches.joinToString()}")
                    // The chosen style is kept by clone package, like the picture, so every
                    // later rebuild marks the clone the same way. Switch off means NONE.
                    val style = if (badgeIcon) badgeStyle else BadgeStyle.NONE
                    val request = source.cloneRequest(newPackage, newLabel, badgeIcon, customIcon = customIcon, removedPermissions = removedPermissions, patches = patches, badgeStyle = style)
                    val startedAt = System.currentTimeMillis()
                    val built = cloner.clone(request, sheetOutput) { percent ->
                        _state.value = CloneState.Running(percent)
                    }
                    // Persist custom icon and badge style only after cloning succeeds.
                    val targetFilesDir = filesDir ?: tempDir.parentFile?.parentFile?.let { File(it, "files") }
                    if (targetFilesDir != null) {
                        customIcon?.let { picture -> CustomIcons.saveToDir(targetFilesDir, newPackage, picture) }
                        customIconDesign?.let { design ->
                            io.github.bl3xand.apkcloner.data.IconDesigns.saveToDir(targetFilesDir, newPackage, design)
                        }
                        IconStyles.saveToDir(targetFilesDir, newPackage, style)
                    }
                    CloneState.Done(built).also {
                        AppLog.info(
                            "Cloned $newPackage: ${it.apks.sumOf(File::length) / ApkOutput.BYTES_IN_MB} MB " +
                                "in ${(System.currentTimeMillis() - startedAt) / 1000}s (${source.apkPaths.size} file(s))"
                        )
                    }
                } catch (e: Exception) {
                    AppLog.error("Cloning ${source.packageName} as $newPackage failed", e)
                    sheetOutput.deleteRecursively()
                    CloneState.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    fun installResult() {
        val apks = (_state.value as? CloneState.Done)?.apks ?: return
        output.installInBackground(apks)
    }

    fun saveResult(uri: Uri) {
        val apks = (_state.value as? CloneState.Done)?.apks ?: return
        output.save(apks, uri)
    }

    /** Called when the clone sheet closes: nothing it produced is kept. */
    fun discard() {
        if (_state.value is CloneState.Running) return
        _state.value = CloneState.Idle
        selected = null
        customIcon = null
        customIconDesign = null
        badgeStyle = BadgeStyle.DOT
        scope.launch(Dispatchers.IO) {
            sheetOutput.deleteRecursively()
            pickedApk.delete()
        }
    }
}
