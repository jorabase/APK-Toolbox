package io.github.bl3xand.apkcloner.ui.main

import android.app.Application
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.ClonePackages
import io.github.bl3xand.apkcloner.clone.build.ApkCloner
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.data.AppRepository
import io.github.bl3xand.apkcloner.data.CloneBackup
import io.github.bl3xand.apkcloner.data.CloneInfo
import io.github.bl3xand.apkcloner.data.CustomIcons
import io.github.bl3xand.apkcloner.data.IconStyles
import io.github.bl3xand.apkcloner.data.InstalledApps
import io.github.bl3xand.apkcloner.install.InstallReceiver
import io.github.bl3xand.apkcloner.install.Installer
import io.github.bl3xand.apkcloner.log.AppLog
import io.github.bl3xand.apkcloner.settings.AppSettings
import io.github.bl3xand.apkcloner.sources.data.SourcesRepository
import io.github.bl3xand.apkcloner.ui.apps.ApkOutput
import io.github.bl3xand.apkcloner.ui.apps.CloneController
import io.github.bl3xand.apkcloner.data.AppLibrarySummary
import io.github.bl3xand.apkcloner.data.AppStats
import io.github.bl3xand.apkcloner.ui.apps.AppSort
import io.github.bl3xand.apkcloner.ui.apps.ClonesFilter
import io.github.bl3xand.apkcloner.ui.apps.sortApps
import io.github.bl3xand.apkcloner.ui.apps.sortClones
import io.github.bl3xand.apkcloner.merge.SplitLoader
import io.github.bl3xand.apkcloner.merge.SplitMerger
import io.github.bl3xand.apkcloner.ui.split.SplitController
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val cloner = ApkCloner(application)
    private val repository = AppRepository(application, cloner)

    // Everything this app writes on its own lives here and is wiped as soon as it is not needed.
    private val tempDir = File(application.cacheDir, "work")
    private val updateOutput = File(tempDir, "update")

    private var allApps: List<ApkSource> = emptyList()
    private var allClones: List<CloneInfo> = emptyList()
    private var query = ""
    private var showSystem = false
    var appsSort: AppSort = AppSort.fromKey(AppSettings(application).appsSort)
        private set
    var clonesSort: AppSort = AppSort.fromKey(AppSettings(application).clonesSort)
        private set

    private var loaded = false

    /** What the list of clones is narrowed to. */
    var clonesFilter = ClonesFilter()
        set(value) {
            field = value
            publishApps()
        }

    /** Which tab is showing; kept here so it survives rotation. */
    var tab = MainTabs.SOURCES

    /** The side of the Cloning tab shown last: installed apps or clones. */
    var cloningSide = MainTabs.APPS

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<MainEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<MainEvent> = _events.asSharedFlow()

    private val output = ApkOutput(application, viewModelScope, _events)

    /** True while the result of a sheet is being installed. */
    val installing: StateFlow<Boolean> = output.installing

    /** Making a new clone, for the clone sheet. */
    val cloning = CloneController(viewModelScope, cloner, repository, tempDir, output, _events, ::setLoading, { allApps }, application.filesDir)

    /** Installing, exporting and merging splits, for the split sheet. */
    val splits = SplitController(application, viewModelScope, cloner, tempDir, output, _events, ::setLoading)

    /** Copies a picked APK/bundle into the cache so the analyzer can read it as a file. */
    fun analyzeFile(uri: android.net.Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val application = getApplication<Application>()
                val name = application.contentResolver.query(
                    uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null,
                )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    ?: uri.lastPathSegment?.substringAfterLast('/') ?: "app.apk"
                val dir = File(application.cacheDir, "analyze").apply { deleteRecursively(); mkdirs() }
                val target = File(dir, "input.apk")
                val input = application.contentResolver.openInputStream(uri)
                checkNotNull(input) { "Cannot read $name" }.use { stream ->
                    target.outputStream().use { stream.copyTo(it, 1 shl 16) }
                }
                MainEvent.AnalyzeFile(target.path, name)
            }
            _events.tryEmit(
                result.getOrElse {
                    MainEvent.Message(R.string.analyze_failed, it.message ?: it.javaClass.simpleName)
                }
            )
        }
    }


    init {
        // Leftovers from a run that was killed mid-clone.
        tempDir.deleteRecursively()
        tempDir.mkdirs()
        // A multi-APK install reports the end of every session as it goes, and reading what is
        // installed takes seconds on a full device: one rescan once the burst settles, not one
        // per session. Delayed (not dropped): a rescan asked for is always done, just once.
        val bursts = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        viewModelScope.launch { bursts.collectLatest { delay(750); refresh() } }
        viewModelScope.launch { InstallReceiver.sessionFinished.collect { bursts.tryEmit(Unit) } }
        viewModelScope.launch { SourcesRepository.get(application).apps.drop(1).collect { onTrackedAppsChanged() } }
    }

    /**
     * A clone can be one that a source keeps current, and what the Sources tab does to it shows
     * here too. Who tracks which clone is cheap to tell again; what is installed is only read
     * again when a tracked clone was installed, updated or removed.
     */
    private fun onTrackedAppsChanged() {
        if (!loaded) return
        val tracked = SourcesRepository.get(getApplication()).installedAsClones()
        val known = allClones.mapTo(HashSet()) { it.app.packageName }
        val reinstalled = allClones.any { tracked[it.app.packageName]?.app?.installedVersion != it.tracked?.app?.installedVersion } ||
            tracked.any { (packageName, entry) -> packageName !in known && entry.installedInfo != null }
        if (reinstalled) {
            refresh()
        } else if (allClones.any { tracked[it.app.packageName]?.app != it.tracked?.app }) {
            allClones = allClones.map { it.withTracked(tracked[it.app.packageName]) }
            publishApps()
        }
    }

    fun setPermissions(fileAccess: Boolean, canInstall: Boolean) {
        val before = _uiState.value
        if (before.hasFileAccess != fileAccess || before.canInstall != canInstall) {
            AppLog.info("Permissions: file access ${if (fileAccess) "granted" else "missing"}, installing apps ${if (canInstall) "allowed" else "not allowed"}")
        }
        _uiState.update { it.copy(hasFileAccess = fileAccess, canInstall = canInstall) }
        if (fileAccess && canInstall) refresh()
    }

    private fun setLoading(loading: Boolean) = _uiState.update { it.copy(loading = loading) }

    fun setQuery(text: String) {
        query = text.trim()
        publishApps()
    }

    fun setShowSystem(show: Boolean) {
        showSystem = show
        publishApps()
    }

    fun setAppsSort(sort: AppSort) {
        appsSort = sort
        AppSettings(getApplication()).appsSort = sort.key
        publishApps()
    }

    fun setClonesSort(sort: AppSort) {
        clonesSort = sort
        AppSettings(getApplication()).clonesSort = sort.key
        publishApps()
    }

    fun togglePinApp(packageName: String) {
        val settings = AppSettings(getApplication())
        val current = settings.pinnedApps
        val pinnedNow = packageName !in current
        settings.pinnedApps = if (pinnedNow) current + packageName else current - packageName
        allApps = allApps.map { if (it.packageName == packageName) it.withPinned(pinnedNow) else it }
        allClones = allClones.map { if (it.app.packageName == packageName) it.withPinned(pinnedNow) else it }
        publishApps()
    }

    fun setCloneNote(clone: CloneInfo, note: String) {
        val trimmed = note.trim()
        val settings = AppSettings(getApplication())
        val updated = settings.cloneNotes.toMutableMap()
        if (trimmed.isEmpty()) updated.remove(clone.app.packageName) else updated[clone.app.packageName] = trimmed
        settings.cloneNotes = updated
        allClones = allClones.map { if (it.app.packageName == clone.app.packageName) it.withNote(trimmed) else it }
        publishApps()
    }

    fun librarySummary(): AppLibrarySummary = AppStats.summarize(allApps, allClones)

    fun updateClone(clone: CloneInfo) = updateClones(listOf(clone))

    /**
     * Makes one more clone of the same original, next to [clone]: by default the first free
     * clone package (`.clone2`, `.clone3`, ...), named and badged with its number so it can
     * be told from the others, or the [name], [target] package and icon [style] the user
     * chose in the form. The same permissions and patches this clone was made with. Built
     * from the installed original; false when there is none to build from, or when a chosen
     * [target] cannot be used. The new clone is its own app, updated from the installed
     * original like any untracked clone - a source keeps only the one clone it tracks up
     * to date.
     */
    fun makeAnotherClone(
        clone: CloneInfo,
        name: String? = null,
        target: String? = null,
        style: BadgeStyle = BadgeStyle.NUMBER,
    ): Boolean {
        if (_uiState.value.updatingClone != null || _uiState.value.batchRunning) return false
        val original = clone.original ?: return false
        val taken = (allApps.map { it.packageName } + allClones.map { it.app.packageName }).toSet()
        val (nextTarget, nextNumber) = ClonePackages.nextFree(clone.originalPackage, taken)
        val chosenTarget = target?.trim()?.takeIf { it.isNotEmpty() } ?: nextTarget
        if (chosenTarget == clone.originalPackage ||
            !CloneRequest.PACKAGE_NAME.matches(chosenTarget) || chosenTarget in taken
        ) {
            AppLog.warn("Another clone of ${clone.originalPackage} refused: $chosenTarget cannot be used")
            return false
        }
        val number = ClonePackages.numberOf(clone.originalPackage, chosenTarget) ?: nextNumber
        val chosenName = name?.trim()?.takeIf { it.isNotEmpty() } ?: ClonePackages.label(original.label, number)
        val removed = clone.tracked?.app?.cloneRemovedPermissions ?: clone.removedPermissions
        val patches = clone.tracked?.app?.clonePatches ?: clone.patches
        AppLog.info("Making another clone of ${clone.originalPackage}: $chosenTarget as \"$chosenName\" (clone $number, $style)")
        rebuildClones(
            listOf(clone),
            "Making another clone of",
            onInstalled = { IconStyles.save(getApplication(), chosenTarget, style) },
        ) {
            original.cloneRequest(
                chosenTarget, chosenName, style != BadgeStyle.NONE, clone.key,
                removed, patches, null, style,
            )
        }
        return true
    }

    /**
     * Re-builds a clone without [removed] - or, with nothing in it, with every permission of the
     * original back in. Like an update it installs over the same package, so the data is kept, and
     * shows progress for the whole wait.
     */
    fun setClonePermissions(clone: CloneInfo, removed: Set<String>) {
        if (removed == clone.removedPermissions) return
        rebuildClones(listOf(clone), "Changing the permissions (${removed.size} removed) of") { it.permissionsRequest(removed, CustomIcons.load(getApplication(), it.app.packageName), IconStyles.load(getApplication(), it.app.packageName)) }
    }

    /**
     * Re-builds a clone with [patches] instead of what it was built with. Like an update it
     * installs over the same package, so the data is kept, and shows progress for the whole wait.
     */
    fun setClonePatches(clone: CloneInfo, patches: Set<String>) {
        if (patches == clone.patches) return
        rebuildClones(listOf(clone), "Changing the patches (${patches.size} on) of") { it.patchesRequest(patches, CustomIcons.load(getApplication(), it.app.packageName), IconStyles.load(getApplication(), it.app.packageName)) }
    }

    /** Files a clone under [categories]; a clone that a source keeps current is filed there instead. */
    fun setCloneCategories(clone: CloneInfo, categories: Set<String>) {
        val settings = AppSettings(getApplication())
        settings.cloneCategories = settings.cloneCategories + (clone.app.packageName to categories)
        allClones = allClones.map { if (it.app.packageName == clone.app.packageName) it.withCategories(categories) else it }
        publishApps()
    }

    /** Keeps a clone at the version it has, or lets it follow its original again. */
    fun setCloneFrozen(clone: CloneInfo, frozen: Boolean) {
        val settings = AppSettings(getApplication())
        settings.frozenClones = if (frozen) settings.frozenClones + clone.app.packageName else settings.frozenClones - clone.app.packageName
        allClones = allClones.map { if (it.app.packageName == clone.app.packageName) it.withFrozen(frozen) else it }
        publishApps()
    }

    /**
     * Recreates the clone a backup describes, from the installed original: same clone
     * package, name, removed permissions, patches, icon mark and custom picture (saved
     * first, so this build and every later update carry them). The backup holds no app
     * data or login - Android does not let another app read it without root - so the
     * restored clone starts fresh and has to be signed in again.
     *
     * False, with the reason said, when there is nothing to build from or the clone
     * package is held by an app signed with another key, which the restore could not be
     * installed over. A clone of ours already on that package is rebuilt over itself,
     * which keeps its data.
     */
    fun restoreClone(backup: CloneBackup.Parsed): Boolean {
        if (_uiState.value.updatingClone != null || _uiState.value.batchRunning) {
            _events.tryEmit(MainEvent.Message(R.string.clone_restore_busy))
            return false
        }
        val original = allApps.firstOrNull { it.packageName == backup.originalPackage }
            ?: allClones.firstOrNull { it.app.packageName == backup.originalPackage }?.app
        if (original == null) {
            AppLog.warn("Clone restore refused: original ${backup.originalPackage} is not installed")
            _events.tryEmit(MainEvent.Message(R.string.clone_restore_no_original, backup.originalPackage))
            return false
        }
        if (repository.isTakenByOther(backup.clonePackage)) {
            AppLog.warn("Clone restore refused: ${backup.clonePackage} is held by another signer")
            _events.tryEmit(MainEvent.Message(R.string.clone_restore_taken, backup.clonePackage))
            return false
        }
        // Rebuilding over a clone of ours has to sign with the key that clone carries, or
        // the system rejects the update; a fresh restore takes the active key.
        val existing = allClones.firstOrNull { it.app.packageName == backup.clonePackage }
        // Claim updatingClone synchronously before launching so a double-tap cannot race.
        _uiState.update { it.copy(updatingClone = backup.clonePackage, rebuildPercent = 0) }
        rebuildPercent = 0
        viewModelScope.launch(Dispatchers.IO) {
            val iconBitmap = backup.customIconPng?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            try {
                AppLog.info(
                    "Restoring clone ${backup.clonePackage} from ${backup.originalPackage} " +
                        "(backup version ${backup.versionName.orEmpty()})",
                )
                val style = backup.effectiveStyle
                val request = original.cloneRequest(
                    backup.clonePackage, backup.label, style != BadgeStyle.NONE,
                    existing?.key, backup.removedPermissions, backup.patches,
                    iconBitmap, style,
                )
                val installed = output.installAndReport(cloner.clone(request, updateOutput) { percent ->
                    rebuildPercent = percent
                    _uiState.update { it.copy(rebuildPercent = percent) }
                })
                // Persist icon/style/note and confirm restore only when the installer really succeeded.
                if (installed) {
                    CloneBackup.saveIcon(getApplication(), backup)
                    if (backup.note.isNotBlank()) {
                        val settings = AppSettings(getApplication())
                        settings.cloneNotes = settings.cloneNotes.toMutableMap().apply {
                            put(backup.clonePackage, backup.note)
                        }
                    }
                    _events.tryEmit(MainEvent.Message(R.string.clone_restore_done, backup.label))
                }
            } catch (e: Exception) {
                AppLog.error("Restoring clone ${backup.clonePackage} failed", e)
                _events.tryEmit(
                    MainEvent.Message(R.string.clone_restore_failed, e.message ?: e.javaClass.simpleName),
                )
            } finally {
                if (iconBitmap != null && !iconBitmap.isRecycled) iconBitmap.recycle()
                // The installer session holds its own copy by now.
                updateOutput.deleteRecursively()
                rebuildPercent = null
                _uiState.update { it.copy(updatingClone = null, rebuildPercent = null) }
            }
        }
        return true
    }

    /** Whether a clone named [packageName] would land on an app that is not a clone made here. */
    fun isTakenByOther(packageName: String): Boolean = repository.isTakenByOther(packageName)

    /** Removes the app that holds the package a clone is to have - the system asks - then calls [onDone]. */
    fun uninstallTaken(packageName: String, onDone: () -> Unit) {
        viewModelScope.launch {
            AppLog.info("Removing $packageName: it holds the package a clone is to have")
            Installer.uninstall(getApplication(), packageName)
            readInstalled()?.let {
                allApps = it.apps
                allClones = it.clones
            }
            publishApps()
            onDone()
        }
    }

    /**
     * Uninstalls a clone through the system prompt, showing progress on its card for the whole
     * wait (like an install) and reloading the list afterwards so the card closes once it is gone.
     */
    fun uninstallClone(clone: CloneInfo) {
        if (_uiState.value.updatingClone != null || _uiState.value.uninstallingClone != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(uninstallingClone = clone.app.packageName) }
            try {
                AppLog.info("Uninstalling clone ${clone.app.packageName}")
                Installer.uninstall(getApplication(), clone.app.packageName)
            } finally {
                readInstalled()?.let {
                    allApps = it.apps
                    allClones = it.clones
                }
                _uiState.update { it.copy(uninstallingClone = null) }
                publishApps()
            }
        }
    }

    /**
     * The Refresh of the Clones side: looks at every clone and its original again and updates
     * the clones that are behind. Says so when there is nothing to do.
     */
    fun refreshClones() {
        if (_uiState.value.updatingClone != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            val installed = readInstalled()
            _uiState.update { it.copy(loading = false) }
            if (installed == null) return@launch
            allApps = installed.apps
            allClones = installed.clones
            publishApps()
            // A clone that a source keeps current is updated from there, with the rest of the tracked apps.
            val outdated = allClones.filter { it.wantsUpdate && it.tracked == null }
            AppLog.info("Clones checked: ${allClones.size}, behind: ${outdated.size}")
            if (outdated.isEmpty()) _events.tryEmit(MainEvent.Message(R.string.clones_up_to_date)) else updateClones(outdated)
        }
    }

    private fun updateClones(clones: List<CloneInfo>) = rebuildClones(clones, "Updating") { it.updateRequest(CustomIcons.load(getApplication(), it.app.packageName), IconStyles.load(getApplication(), it.app.packageName)) }

    /** The last progress a rebuild reported, so the bar can resume where it was. */
    var rebuildPercent: Int? = null
        private set

    /**
     * Builds each clone again from its original as [request] describes and installs the result over
     * it, one after another. [action] names what is being done, for the log.
     */
    private fun rebuildClones(
        clones: List<CloneInfo>,
        action: String,
        onInstalled: (() -> Unit)? = null,
        request: (CloneInfo) -> CloneRequest?,
    ) {
        if (clones.isEmpty() || _uiState.value.updatingClone != null || _uiState.value.batchRunning) return
        // Claim updatingClone synchronously to prevent double-tap launches.
        _uiState.update { it.copy(updatingClone = clones.first().app.packageName, rebuildPercent = 0) }
        rebuildPercent = 0
        viewModelScope.launch(Dispatchers.IO) {
            try {
                for (clone in clones) {
                    val build = request(clone) ?: continue
                    _uiState.update { it.copy(updatingClone = clone.app.packageName, rebuildPercent = 0) }
                    rebuildPercent = 0
                    try {
                        AppLog.info("$action clone ${clone.app.packageName}")
                        val installed = output.installAndReport(cloner.clone(build, updateOutput) { percent ->
                            rebuildPercent = percent
                            _uiState.update { it.copy(rebuildPercent = percent) }
                        })
                        if (installed) onInstalled?.invoke()
                    } catch (e: Exception) {
                        AppLog.error("$action clone ${clone.app.packageName} failed", e)
                        _events.tryEmit(MainEvent.Message(R.string.status_failed, e.message ?: e.javaClass.simpleName))
                    } finally {
                        // The installer session holds its own copy by now.
                        updateOutput.deleteRecursively()
                    }
                }
            } finally {
                rebuildPercent = null
                _uiState.update { it.copy(updatingClone = null, rebuildPercent = null) }
            }
        }
    }

    // ---- Batch selection, clone and export ---------------------------------------------

    @Volatile private var batchCancelled = false

    fun setBatchSelecting(on: Boolean) {
        if (_uiState.value.batchRunning) return
        _uiState.update { it.copy(batchSelecting = on, batchSelected = if (on) it.batchSelected else emptySet()) }
    }

    fun toggleBatchSelected(packageName: String) {
        _uiState.update {
            it.copy(batchSelected = if (packageName in it.batchSelected) it.batchSelected - packageName else it.batchSelected + packageName)
        }
    }

    /** Ticks everything the current list shows, or clears the ticks when all are ticked. */
    fun toggleBatchSelectAll() {
        val visible = (if (tab == MainTabs.CLONES) _uiState.value.clones.map { it.app.packageName }
            else _uiState.value.apps.map { it.packageName }).toSet()
        _uiState.update {
            it.copy(batchSelected = if (visible.isNotEmpty() && visible.all { pkg -> pkg in it.batchSelected }) emptySet() else visible)
        }
    }

    fun cancelBatch() { batchCancelled = true }

    /** The ticked rows as sources: an installed app itself; a clone exports as itself but clones from its original. */
    private fun batchSources(forClone: Boolean): List<ApkSource> {
        val selected = _uiState.value.batchSelected
        val result = LinkedHashMap<String, ApkSource>()
        for (app in allApps) if (app.packageName in selected) result[app.packageName] = app
        for (clone in allClones) if (clone.app.packageName in selected) {
            val source = if (forClone) clone.original else clone.app
            if (source != null) result[source.packageName] = source
        }
        return result.values.toList()
    }

    /**
     * Clones every ticked app one after another: next free clone package, number badge,
     * install prompt per app as Android requires. A failure does not stop the queue;
     * the summary at the end names what worked and what did not.
     */
    fun batchClone() {
        if (_uiState.value.batchRunning || _uiState.value.updatingClone != null) return
        val sources = batchSources(forClone = true)
        if (sources.isEmpty()) { _events.tryEmit(MainEvent.Message(R.string.batch_none_selected)); return }
        batchCancelled = false
        val batchOutput = File(tempDir, "batch-clone")
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(batchRunning = true, batchStatus = "0/${sources.size}") }
            val taken = (allApps.map { it.packageName } + allClones.map { it.app.packageName }).toMutableSet()
            val done = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for ((index, source) in sources.withIndex()) {
                if (batchCancelled) break
                _uiState.update { it.copy(batchStatus = "${index + 1}/${sources.size} ${source.label}") }
                val (target, number) = ClonePackages.nextFree(source.packageName, taken)
                taken += target
                try {
                    val request = source.cloneRequest(
                        target, ClonePackages.label(source.label, number), true,
                        badgeStyle = BadgeStyle.NUMBER,
                    )
                    val installed = output.installAndReport(cloner.clone(request, batchOutput) { })
                    if (installed) {
                        IconStyles.save(getApplication(), target, BadgeStyle.NUMBER)
                        done += source.label
                        AppLog.info("Batch clone ${index + 1}/${sources.size}: ${source.packageName} as $target")
                    } else {
                        failed += "${source.label}: ${getApplication<Application>().getString(R.string.status_failed, target)}"
                    }
                } catch (e: Exception) {
                    AppLog.error("Batch clone of ${source.packageName} failed", e)
                    failed += "${source.label}: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    batchOutput.deleteRecursively()
                }
            }
            _uiState.update { it.copy(batchRunning = false, batchStatus = null, batchSelecting = false, batchSelected = emptySet()) }
            val summary = buildString {
                append("${done.size}/${sources.size}")
                if (batchCancelled) append(" ").append(getApplication<Application>().getString(R.string.batch_cancelled_suffix))
                if (failed.isNotEmpty()) append("\n").append(failed.joinToString("\n"))
            }
            _events.tryEmit(MainEvent.Message(R.string.batch_summary, summary))
            refresh()
        }
    }

    /**
     * Exports every ticked app into the chosen folder, one after another: an .apks archive
     * of all parts, or one merged single .apk when [single]. Failures are collected and
     * named in the summary; the queue only stops when cancelled between apps.
     */
    fun batchExport(treeUri: android.net.Uri, single: Boolean) {
        if (_uiState.value.batchRunning) return
        val sources = batchSources(forClone = false)
        if (sources.isEmpty()) { _events.tryEmit(MainEvent.Message(R.string.batch_none_selected)); return }
        batchCancelled = false
        val application = getApplication<Application>()
        val workDir = File(tempDir, "batch-export")
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(batchRunning = true, batchStatus = "0/${sources.size}") }
            val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri),
            )
            val done = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for ((index, source) in sources.withIndex()) {
                if (batchCancelled) break
                _uiState.update { it.copy(batchStatus = "${index + 1}/${sources.size} ${source.label}") }
                try {
                    val safe = source.label.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { source.packageName }
                    val version = source.versionName?.let { "-$it" }.orEmpty()
                    val name = if (single) "$safe$version.apk" else "$safe$version.apks"
                    val mime = if (single) "application/vnd.android.package-archive" else "application/octet-stream"
                    val document = android.provider.DocumentsContract.createDocument(
                        application.contentResolver, parent, mime, name,
                    ) ?: error("Cannot create $name")
                    try {
                        val stream = application.contentResolver.openOutputStream(document, "wt")
                        checkNotNull(stream) { "Cannot open $name" }.use { out ->
                            if (single) writeSingleApk(source, workDir, out) else writeApksArchive(source, out)
                        }
                    } catch (e: Exception) {
                        // Avoid leaving empty/partial documents behind in the user's folder.
                        runCatching { android.provider.DocumentsContract.deleteDocument(application.contentResolver, document) }
                        throw e
                    }
                    done += source.label
                    AppLog.info("Batch export ${index + 1}/${sources.size}: ${source.packageName} as $name")
                } catch (e: Exception) {
                    AppLog.error("Batch export of ${source.packageName} failed", e)
                    failed += "${source.label}: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    workDir.deleteRecursively()
                }
            }
            _uiState.update { it.copy(batchRunning = false, batchStatus = null, batchSelecting = false, batchSelected = emptySet()) }
            val summary = buildString {
                append("${done.size}/${sources.size}")
                if (batchCancelled) append(" ").append(getApplication<Application>().getString(R.string.batch_cancelled_suffix))
                if (failed.isNotEmpty()) append("\n").append(failed.joinToString("\n"))
            }
            _events.tryEmit(MainEvent.Message(R.string.batch_summary, summary))
        }
    }

    /** All parts of [source] as one .apks zip; a single-APK app is still zipped so the set is uniform. */
    private fun writeApksArchive(source: ApkSource, out: java.io.OutputStream) {
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.setLevel(0)
            source.apkPaths.forEachIndexed { index, path ->
                val file = File(path)
                zip.putNextEntry(java.util.zip.ZipEntry(if (index == 0) "base.apk" else file.name))
                file.inputStream().use { it.copyTo(zip, 1 shl 16) }
                zip.closeEntry()
            }
        }
    }

    /** One installable .apk: copied as-is when there is one part, merged and re-signed when split. */
    private fun writeSingleApk(source: ApkSource, workDir: File, out: java.io.OutputStream) {
        if (source.apkPaths.size <= 1) {
            File(source.apkPaths.first()).inputStream().use { it.copyTo(out, 1 shl 16) }
            return
        }
        val splitSource = SplitLoader(getApplication()).fromInstalled(source)
        val result = SplitMerger(cloner).merge(
            splitSource, splitSource.entries.map { it.name }.toSet(), sign = true, force = false, workDir,
        ) { }
        result.apk.inputStream().use { it.copyTo(out, 1 shl 16) }
    }


    fun refresh() {
        if (!_uiState.value.permissionsGranted) return
        viewModelScope.launch {
            // Later refreshes replace the lists silently instead of flashing the progress bar.
            if (!loaded) _uiState.update { it.copy(loading = true) }
            val installed = readInstalled()
            _uiState.update { it.copy(loading = false) }
            if (installed == null) return@launch
            loaded = true
            allApps = installed.apps
            allClones = installed.clones
            publishApps()
        }
    }

    /**
     * What is installed, read off the main thread. The system can fail to answer - too many
     * packages for one reply, or a package that goes away while it is read - and then the lists
     * stay as they were rather than the app going down.
     */
    private suspend fun readInstalled(): InstalledApps? = withContext(Dispatchers.IO) {
        runCatching { repository.installed() }
            .onFailure { AppLog.error("Reading the installed apps failed", it) }
            .getOrNull()
    }

    private fun publishApps() {
        fun matchesApp(app: ApkSource) =
            query.isEmpty() || app.label.contains(query, true) || app.packageName.contains(query, true)
        fun matchesClone(clone: CloneInfo) =
            matchesApp(clone.app) ||
                clone.originalPackage.contains(query, true) ||
                clone.note.contains(query, true)
        val filteredApps = sortApps(allApps.filter { (showSystem || !it.isSystem) && matchesApp(it) }, appsSort)
        val filteredSplits = sortApps(allApps.filter { it.apkPaths.size > 1 && (showSystem || !it.isSystem) && matchesApp(it) }, appsSort)
        val filteredClones = sortClones(allClones.filter { matchesClone(it) && clonesFilter.matches(it) }, clonesSort)
        _uiState.update { state ->
            state.copy(
                apps = filteredApps,
                splitApps = filteredSplits,
                clones = filteredClones,
                outdatedClones = allClones.count { it.updateAvailable },
            )
        }
    }
}
