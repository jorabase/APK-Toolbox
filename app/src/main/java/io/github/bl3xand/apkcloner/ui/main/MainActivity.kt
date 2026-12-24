package io.github.bl3xand.apkcloner.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.tabs.TabLayout
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.compat.parcelable
import io.github.bl3xand.apkcloner.compat.parcelableList
import io.github.bl3xand.apkcloner.databinding.ActivityMainBinding
import io.github.bl3xand.apkcloner.settings.AppSettings
import io.github.bl3xand.apkcloner.sources.ui.SheetAction
import io.github.bl3xand.apkcloner.sources.ui.SourcesDialogs
import io.github.bl3xand.apkcloner.sources.ui.SourcesTab
import io.github.bl3xand.apkcloner.sources.ui.SourcesViewModel
import io.github.bl3xand.apkcloner.ui.IconLoader
import io.github.bl3xand.apkcloner.ui.Messages
import io.github.bl3xand.apkcloner.data.AppStats
import io.github.bl3xand.apkcloner.sources.data.SourcesBackup
import io.github.bl3xand.apkcloner.ui.apps.AppActions
import io.github.bl3xand.apkcloner.ui.apps.AppAdapter
import io.github.bl3xand.apkcloner.ui.apps.AppSort
import io.github.bl3xand.apkcloner.ui.showError
import io.github.bl3xand.apkcloner.ui.toast
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.bl3xand.apkcloner.ui.apps.ClonesFilter
import io.github.bl3xand.apkcloner.ui.apps.askCloneCategories
import io.github.bl3xand.apkcloner.ui.apps.askClonesFilter
import io.github.bl3xand.apkcloner.ui.clone.CloneAdapter
import io.github.bl3xand.apkcloner.ui.clone.CloneDetailSheet
import io.github.bl3xand.apkcloner.ui.clone.CloneSheet
import io.github.bl3xand.apkcloner.ui.clone.openClonePage
import io.github.bl3xand.apkcloner.ui.confirm
import io.github.bl3xand.apkcloner.ui.setSwipeColors
import io.github.bl3xand.apkcloner.ui.show
import io.github.bl3xand.apkcloner.ui.showSheet
import io.github.bl3xand.apkcloner.ui.split.SplitMode
import io.github.bl3xand.apkcloner.ui.split.SplitSheet
import io.github.bl3xand.apkcloner.update.UpdateNotifications
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()

    /** The tracked apps; a clone that a source keeps current is changed through them. */
    private val sourcesViewModel: SourcesViewModel by viewModels()
    private lateinit var sourcesTab: SourcesTab

    /** Before Android 11: the answer comes back through onResume, which looks at the grant again. */
    private val requestStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val pickApk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.cloning.loadFile(uri)
    }

    private val pickToInstall = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.splits.loadFiles(uris, SplitMode.INSTALL)
    }
    private val pickToMerge = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.splits.loadFiles(uris, SplitMode.MERGE)
    }
    private val pickToAnalyze = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.analyzeFile(uri)
    }
    private val pickBatchFolderApks = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.batchExport(uri, single = false)
    }
    private val pickBatchFolderSingle = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.batchExport(uri, single = true)
    }

    // A clone backup file: read and fully validated first, so a bad file changes nothing,
    // then what it would recreate is shown before anything is built.
    private val pickCloneBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val parsed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val text = (contentResolver.openInputStream(uri) ?: error("Cannot open backup file"))
                        .bufferedReader().use { it.readText() }
                    io.github.bl3xand.apkcloner.data.CloneBackup.parse(text)
                }
            }
            parsed.onFailure { error ->
                io.github.bl3xand.apkcloner.log.AppLog.warn("Clone backup file rejected: ${error.message}")
                Messages.show(getString(R.string.clone_restore_invalid, error.message ?: error.javaClass.simpleName))
            }.onSuccess { backup ->
                if (confirm(
                        getString(R.string.clone_restore),
                        getString(
                            R.string.clone_restore_message,
                            backup.label, backup.clonePackage, backup.originalPackage,
                        ),
                    )
                ) {
                    viewModel.restoreClone(backup)
                }
            }
        }
    }

    // Registered at activity scope so the Sources tab chip stays lifecycle-safe across rotations.
    private val pickSourcesImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val appContext = applicationContext
        val repo = sourcesViewModel.repo
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    (appContext.contentResolver.openInputStream(uri) ?: error("Cannot open selected file"))
                        .bufferedReader().use { it.readText() }
                }
                val ids = repo.backup.appIdsInImportJson(text)
                val conflicts = ids.count { repo.entry(it) != null }
                if (conflicts > 0 && !confirm(
                        getString(R.string.sources_import_json),
                        io.github.bl3xand.apkcloner.sources.core.Tr.get("importOverwriteWarning", conflicts.toString()),
                    )
                ) {
                    return@launch
                }
                val (apps, _) = withContext(Dispatchers.IO) {
                    repo.backup.importJson(text).also { repo.addMissingCategories() }
                }
                sourcesViewModel.settingsChanged()
                toast(io.github.bl3xand.apkcloner.sources.core.Tr.get("importedX", io.github.bl3xand.apkcloner.sources.core.Tr.plural("apps", apps.size).lowercase()))
            } catch (e: Exception) {
                showError(e)
            }
        }
    }

    private val createSourcesExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        val appContext = applicationContext
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    (appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination file")).use {
                        it.write(sourcesViewModel.repo.backup.generateExportJson(overrideExportSettings = 0).toString(4).toByteArray())
                    }
                }
                toast(io.github.bl3xand.apkcloner.sources.core.Tr.get("exportDone"))
            } catch (e: Exception) {
                showError(e)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The chosen accent colour, over the dynamic colours of the base theme and before
        // anything is built from it. Sheets and dialogs wrap this activity, so the same
        // overlay reaches them; the default accent applies nothing at all.
        AppSettings(this).accentColor.overlayRes.takeIf { it != 0 }?.let { theme.applyStyle(it, true) }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val listBottomPadding = binding.listApps.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            binding.bottomBar.updatePadding(bottom = bars.bottom)
            binding.listClones.updatePadding(bottom = listBottomPadding + bars.bottom)
            insets
        }

        val icons = IconLoader(lifecycleScope, packageManager)
        // Held down, an app row offers quick power-user actions (Analyze, Pin, Open, App Info, Copy, Share).
        val appActions = { app: io.github.bl3xand.apkcloner.data.ApkSource ->
            SourcesDialogs(this).showActions(
                app.label,
                listOf(
                    SheetAction(R.drawable.ic_info, getString(R.string.analyze_pick)) {
                        io.github.bl3xand.apkcloner.ui.analyze.AnalyzeSheet.showInstalled(supportFragmentManager, app.packageName)
                    },
                    SheetAction(R.drawable.ic_pin, getString(if (app.isPinned) R.string.app_unpin else R.string.app_pin)) {
                        viewModel.togglePinApp(app.packageName)
                    },
                    SheetAction(R.drawable.ic_open, getString(R.string.app_open)) {
                        AppActions.openApp(this, app.packageName)
                    },
                    SheetAction(R.drawable.ic_info_outline, getString(R.string.app_system_info)) {
                        AppActions.openSystemAppInfo(this, app.packageName)
                    },
                    SheetAction(R.drawable.ic_copy, getString(R.string.app_copy_package)) {
                        AppActions.copyToClipboard(this, app.label, app.packageName)
                    },
                    SheetAction(R.drawable.ic_share, getString(R.string.export_single_share)) {
                        viewModel.splits.shareSingleApp(app)
                    },
                ),
            )
        }
        val appAdapter = AppAdapter(icons, viewModel.cloning::select, appActions)
        appAdapter.onToggleSelect = { viewModel.toggleBatchSelected(it.packageName) }
        val cloneAdapter = CloneAdapter(
            icons,
            onClick = { clone ->
                // The PIN, when one is set, gates the clone page inside this app.
                openClonePage {
                    if (supportFragmentManager.findFragmentByTag(CloneDetailSheet.TAG) == null) {
                        CloneDetailSheet.newInstance(clone).show(supportFragmentManager, CloneDetailSheet.TAG)
                    }
                }
            },
            // Held down, a clone is filed under categories, as a tracked app is from its menu.
            onLongClick = { clone ->
                lifecycleScope.launch {
                    val chosen = askCloneCategories(clone.categories) ?: return@launch
                    val tracked = clone.tracked
                    if (tracked != null) sourcesViewModel.update(listOf(tracked.app.id)) { it.copy(categories = chosen.toList()) }
                    else viewModel.setCloneCategories(clone, chosen)
                }
            },
        )
        val installAdapter = AppAdapter(icons, { viewModel.splits.selectApp(it, SplitMode.EXPORT) }, appActions)
        val splitAdapter = AppAdapter(icons, { viewModel.splits.selectApp(it, SplitMode.MERGE) }, appActions)
        cloneAdapter.onToggleSelect = { viewModel.toggleBatchSelected(it.app.packageName) }
        binding.listApps.adapter = appAdapter
        binding.listInstall.adapter = installAdapter
        binding.listSplit.adapter = splitAdapter
        binding.listClones.adapter = cloneAdapter

        for (title in TAB_TITLES) binding.tabs.addTab(binding.tabs.newTab().setText(title))
        sourcesTab = SourcesTab(this, binding)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.uiState.value.batchSelecting && !viewModel.uiState.value.batchRunning) {
                    viewModel.setBatchSelecting(false)
                } else if (!sourcesTab.onBackPressed()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        if (savedInstanceState == null) handleIntent(intent)
        showTab()
        binding.tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                viewModel.tab = when (tab.position) {
                    POSITION_SOURCES -> MainTabs.SOURCES
                    POSITION_CLONING -> viewModel.cloningSide
                    POSITION_INSTALL -> MainTabs.INSTALL
                    else -> MainTabs.SPLIT
                }
                render(viewModel.uiState.value)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        binding.toggleCloning.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val side = if (checkedId == R.id.buttonSideClones) MainTabs.CLONES else MainTabs.APPS
            viewModel.cloningSide = side
            if ((viewModel.tab == MainTabs.APPS || viewModel.tab == MainTabs.CLONES) && viewModel.tab != side) {
                viewModel.tab = side
                render(viewModel.uiState.value)
            }
        }

        binding.buttonClearSearch.setOnClickListener { binding.editSearch.text?.clear() }
        binding.editSearch.doAfterTextChanged {
            binding.buttonClearSearch.isVisible = !it.isNullOrEmpty()
            // Each side filters its own lists by the same box.
            viewModel.setQuery(it?.toString().orEmpty())
            sourcesTab.onQuery(it?.toString().orEmpty())
        }
        binding.chipClonesRefresh.setOnClickListener { viewModel.refreshClones() }
        binding.chipCloneRestore.setOnClickListener {
            pickCloneBackup.launch(arrayOf("application/json", "*/*"))
        }
        // Pulling the clones list down refreshes the same way; the chip stays for those who use it.
        binding.swipeClones.setSwipeColors()
        binding.swipeClones.setOnRefreshListener { viewModel.refreshClones() }
        binding.chipSystem.setOnCheckedChangeListener { _, checked -> viewModel.setShowSystem(checked) }
        binding.chipAppsSort.setOnClickListener {
            val isClones = viewModel.tab == MainTabs.CLONES
            val current = if (isClones) viewModel.clonesSort else viewModel.appsSort
            SourcesDialogs(this).showActions(
                getString(R.string.sort_title),
                AppSort.entries.map { order ->
                    val prefix = if (order == current) "✓ " else ""
                    SheetAction(R.drawable.ic_tune, prefix + getString(order.labelRes)) {
                        if (isClones) viewModel.setClonesSort(order) else viewModel.setAppsSort(order)
                    }
                },
            )
        }
        binding.chipAppsStats.setOnClickListener {
            val summary = viewModel.librarySummary()
            val message = getString(
                R.string.stats_body,
                summary.totalApps,
                summary.totalClones,
                summary.outdatedClones,
                summary.pinnedApps,
                AppStats.formatBytes(summary.totalApkBytes),
                AppStats.formatBytes(summary.cloneApkBytes),
            )
            showSheet(getString(R.string.stats_title), message = message)
        }
        binding.chipSourcesShare.setOnClickListener {
            sourcesTab.showExportImportSheet(
                onSaveToFile = {
                    createSourcesExport.launch("${SourcesBackup.EXPORT_FILE_PREFIX}-${Instant.now().toString().take(10)}.json")
                },
                onImportFromFile = {
                    pickSourcesImport.launch(arrayOf("*/*"))
                },
            )
        }
        binding.chipAnalyze.setOnClickListener { pickToAnalyze.launch(arrayOf("*/*")) }
        binding.chipBatchSelect.setOnClickListener {
            viewModel.setBatchSelecting(!viewModel.uiState.value.batchSelecting)
        }
        binding.buttonBatchAll.setOnClickListener { viewModel.toggleBatchSelectAll() }
        binding.buttonBatchClone.setOnClickListener { viewModel.batchClone() }
        binding.buttonBatchCancel.setOnClickListener { viewModel.cancelBatch() }
        binding.buttonBatchClose.setOnClickListener { viewModel.setBatchSelecting(false) }
        binding.buttonBatchExport.setOnClickListener {
            SourcesDialogs(this).showActions(
                getString(R.string.batch_export),
                listOf(
                    SheetAction(R.drawable.ic_download, getString(R.string.batch_export_apks)) {
                        pickBatchFolderApks.launch(null)
                    },
                    SheetAction(R.drawable.ic_download, getString(R.string.batch_export_single)) {
                        pickBatchFolderSingle.launch(null)
                    },
                ),
            )
        }
        binding.chipClonesFilter.setOnClickListener {
            lifecycleScope.launch { askClonesFilter(viewModel.clonesFilter)?.let(::applyClonesFilter) }
        }
        binding.chipClonesClearFilter.setOnClickListener { applyClonesFilter(ClonesFilter()) }
        // Every tab has a button that says what the tab is for.
        val showTabInfo = { _: View ->
            val (title, text) = TAB_INFO.getValue(viewModel.tab)
            showSheet(getString(title), message = getString(text))
            Unit
        }
        binding.buttonTabInfo.setOnClickListener(showTabInfo)
        binding.buttonSourcesInfo.setOnClickListener(showTabInfo)
        binding.buttonGrantFiles.setOnClickListener {
            // Access to all files is a switch in the settings since Android 11; before that it
            // was a permission asked for like any other.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) openSettings(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            else requestStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        binding.buttonGrantInstall.setOnClickListener {
            openSettings(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
        }
        binding.buttonPickApk.setOnClickListener {
            // Bundles have no MIME type of their own, so the pickers for them accept anything.
            when (viewModel.tab) {
                MainTabs.SOURCES -> sourcesTab.onBarButton()
                MainTabs.INSTALL -> pickToInstall.launch(arrayOf("*/*"))
                MainTabs.SPLIT -> pickToMerge.launch(arrayOf("*/*"))
                else -> pickApk.launch(APK_MIME_TYPES)
            }
        }
        binding.buttonSettings.setOnClickListener {
            if (supportFragmentManager.findFragmentByTag(SettingsSheet.TAG) == null) {
                SettingsSheet().show(supportFragmentManager, SettingsSheet.TAG)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        render(state)
                        appAdapter.submitList(state.apps)
                        installAdapter.submitList(state.apps)
                        splitAdapter.submitList(state.splitApps)
                        cloneAdapter.submitList(state.clones)
                        cloneAdapter.updating = state.updatingClone
                        appAdapter.selecting = state.batchSelecting
                        appAdapter.selected = state.batchSelected
                        cloneAdapter.selecting = state.batchSelecting
                        cloneAdapter.selected = state.batchSelected
                    }
                }
                launch { viewModel.events.collect(::handle) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
        showTab()
    }

    /** Brings the tab strip and the Cloning switch in line with the tab kept in the view model. */
    private fun showTab() {
        val tab = viewModel.tab
        if (tab == MainTabs.APPS || tab == MainTabs.CLONES) viewModel.cloningSide = tab
        binding.toggleCloning.check(if (viewModel.cloningSide == MainTabs.CLONES) R.id.buttonSideClones else R.id.buttonSideInstalled)
        val position = when (tab) {
            MainTabs.SOURCES -> POSITION_SOURCES
            MainTabs.INSTALL -> POSITION_INSTALL
            MainTabs.SPLIT -> POSITION_SPLIT
            else -> POSITION_CLONING
        }
        if (binding.tabs.selectedTabPosition != position) binding.tabs.getTabAt(position)?.select() else render(viewModel.uiState.value)
    }

    /**
     * Besides a plain launch: the "updates available" notification asks for the Clones tab, and
     * APK files can be shared or opened into the app to be installed or merged.
     */
    private fun handleIntent(intent: Intent) {
        if (intent.hasExtra(EXTRA_TAB)) viewModel.tab = intent.getIntExtra(EXTRA_TAB, MainTabs.APPS)
        // A shared link, a configuration link or a tapped notification of the Sources tab.
        if (sourcesTab.handleIntent(intent)) {
            viewModel.tab = MainTabs.SOURCES
            return
        }
        val uris = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(intent.parcelable<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.parcelableList<Uri>(Intent.EXTRA_STREAM)
            else -> emptyList()
        }
        viewModel.splits.offerFiles(uris)
    }

    override fun onResume() {
        super.onResume()
        // Both grants happen on system settings screens, so re-check every time we come back.
        // This also picks up apps installed, updated or removed in the meantime.
        UpdateNotifications.cancelOutdated(this)
        sourcesTab.onResume()
        viewModel.setPermissions(
            fileAccess = hasFileAccess(),
            canInstall = packageManager.canRequestPackageInstalls(),
        )
    }

    override fun onPause() {
        super.onPause()
        sourcesTab.onPause()
    }

    override fun onStart() {
        super.onStart()
        Messages.attach(this)
    }

    override fun onStop() {
        Messages.detach(this)
        super.onStop()
    }

    override fun onDestroy() {
        sourcesTab.onDestroy()
        super.onDestroy()
    }

    /** Opens the page of the clone [packageName] in the Clones tab, from wherever it is asked. */
    fun showClone(packageName: String) {
        viewModel.tab = MainTabs.CLONES
        showTab()
        // The same PIN gate as tapping the clone in the list.
        openClonePage {
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return@openClonePage
            (supportFragmentManager.findFragmentByTag(CloneDetailSheet.TAG) as? CloneDetailSheet)?.dismiss()
            CloneDetailSheet.newInstance(packageName).show(supportFragmentManager, CloneDetailSheet.TAG)
        }
    }

    /** Opens the page of the tracked app [id] in the Sources tab, from wherever it is asked. */
    fun showTrackedApp(id: String) {
        viewModel.tab = MainTabs.SOURCES
        showTab()
        sourcesTab.openApp(id)
    }

    private fun applyClonesFilter(filter: ClonesFilter) {
        viewModel.clonesFilter = filter
        // The list may look the same with another filter; the chip that clears it must not.
        binding.chipClonesClearFilter.isVisible = !filter.isNeutral
    }

    private fun render(state: MainUiState) {
        val ready = state.permissionsGranted
        val tab = viewModel.tab
        val appsTab = tab == MainTabs.APPS
        binding.permissionGroup.isVisible = !ready
        binding.cardFiles.isVisible = !state.hasFileAccess
        binding.cardInstall.isVisible = !state.canInstall
        binding.contentGroup.isVisible = ready
        binding.toggleCloning.isVisible = tab == MainTabs.APPS || tab == MainTabs.CLONES
        binding.systemRow.isVisible = tab != MainTabs.SOURCES
        binding.chipSystem.isVisible = tab != MainTabs.CLONES
        // The Clones side has the same Refresh as Sources: check everything, update what is behind.
        binding.chipClonesRefresh.isVisible = tab == MainTabs.CLONES
        binding.chipClonesFilter.isVisible = tab == MainTabs.CLONES
        binding.chipCloneRestore.isVisible = tab == MainTabs.CLONES
        binding.chipClonesClearFilter.isVisible = tab == MainTabs.CLONES && !viewModel.clonesFilter.isNeutral
        binding.chipClonesRefresh.isEnabled = state.updatingClone == null
        binding.chipBatchSelect.isVisible = tab == MainTabs.APPS || tab == MainTabs.CLONES
        binding.chipBatchSelect.isChecked = state.batchSelecting
        binding.batchBar.isVisible = state.batchSelecting || state.batchRunning
        binding.textBatchCount.text = state.batchStatus
            ?: getString(R.string.batch_selected_count, state.batchSelected.size)
        binding.buttonBatchAll.isVisible = !state.batchRunning
        binding.buttonBatchClone.isVisible = !state.batchRunning
        binding.buttonBatchExport.isVisible = !state.batchRunning
        binding.buttonBatchClose.isVisible = !state.batchRunning
        binding.buttonBatchCancel.isVisible = state.batchRunning
        val hasSelection = state.batchSelected.isNotEmpty()
        binding.buttonBatchClone.isEnabled = hasSelection
        binding.buttonBatchExport.isEnabled = hasSelection
        binding.listApps.isVisible = appsTab
        binding.swipeClones.isVisible = tab == MainTabs.CLONES
        binding.listInstall.isVisible = tab == MainTabs.INSTALL
        binding.listSplit.isVisible = tab == MainTabs.SPLIT
        // The Clones side has nothing to pick; its one action is the Refresh chip.
        binding.bottomBar.isVisible = ready && tab != MainTabs.CLONES
        binding.buttonPickApk.isEnabled = true
        binding.buttonPickApk.setIconResource(R.drawable.ic_folder)
        binding.buttonPickApk.text = when (tab) {
            MainTabs.INSTALL -> getString(R.string.button_pick_install)
            MainTabs.SPLIT -> getString(R.string.button_pick_split)
            else -> getString(R.string.button_pick_apk)
        }
        binding.progress.isVisible = state.loading || state.batchRunning || (tab == MainTabs.CLONES && state.updatingClone != null)
        // A rebuild in progress fills the bar with its real percent; loading keeps the plain run.
        binding.progress.show(
            state.loading || state.batchRunning || (tab == MainTabs.CLONES && state.updatingClone != null),
            state.rebuildPercent?.toDouble()?.takeIf { tab == MainTabs.CLONES && state.updatingClone != null },
        )
        // The pull-to-refresh spinner goes and stops with the same work the bar shows.
        if (tab == MainTabs.CLONES) binding.swipeClones.isRefreshing = state.loading || state.updatingClone != null

        val empty = when (tab) {
            MainTabs.CLONES -> state.clones.isEmpty()
            MainTabs.SPLIT -> state.splitApps.isEmpty()
            else -> state.apps.isEmpty()
        }
        binding.textEmpty.isVisible = ready && !state.loading && empty
        binding.textEmpty.setText(
            when (tab) {
                MainTabs.CLONES -> R.string.empty_clones
                MainTabs.SPLIT -> R.string.empty_split
                else -> R.string.empty_list
            }
        )
        // The Sources tab draws its own state over the shared pieces of the screen.
        sourcesTab.setActive(tab == MainTabs.SOURCES, ready)
    }

    private fun handle(event: MainEvent) {
        val sheetShown = supportFragmentManager.findFragmentByTag(CloneSheet.TAG) != null ||
            supportFragmentManager.findFragmentByTag(SplitSheet.TAG) != null
        when (event) {
            is MainEvent.SourceReady -> if (!sheetShown) CloneSheet().show(supportFragmentManager, CloneSheet.TAG)
            MainEvent.SplitSourceReady -> if (!sheetShown) SplitSheet().show(supportFragmentManager, SplitSheet.TAG)
            MainEvent.FilesReceived -> askWhatToDoWithFiles()
            is MainEvent.Message -> Messages.show(getString(event.text, event.argument))
            is MainEvent.ShareApk -> shareApk(event)
            is MainEvent.AnalyzeFile ->
                io.github.bl3xand.apkcloner.ui.analyze.AnalyzeSheet
                    .showFile(supportFragmentManager, event.path, event.name)
        }
    }

    /** Hands the single .apk in the cache to whichever app the user shares it with. */
    private fun shareApk(event: MainEvent.ShareApk) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.sources", java.io.File(event.path),
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, event.label)
                // How it was signed travels with it, so a re-signed merge is never a surprise.
                putExtra(Intent.EXTRA_TEXT, getString(event.note))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.export_single_share)))
        }.onFailure { error ->
            io.github.bl3xand.apkcloner.log.AppLog.error("Sharing APK failed", error)
            Messages.show(getString(R.string.save_failed, error.message ?: error.javaClass.simpleName))
        }
    }

    /** The same files can be installed as they are or merged into one APK first. */
    private fun askWhatToDoWithFiles() {
        val uris = viewModel.splits.pendingFiles
        if (uris.isEmpty()) return
        fun go(mode: SplitMode) {
            viewModel.tab = if (mode == SplitMode.INSTALL) MainTabs.INSTALL else MainTabs.SPLIT
            showTab()
            viewModel.splits.loadFiles(uris, mode)
        }
        // The sheet of actions every other menu of the app is.
        SourcesDialogs(this).showActions(
            getString(R.string.files_received_title),
            listOf(
                SheetAction(R.drawable.ic_install, getString(R.string.files_action_install)) { go(SplitMode.INSTALL) },
                SheetAction(R.drawable.ic_merge, getString(R.string.files_action_merge)) { go(SplitMode.MERGE) },
                SheetAction(R.drawable.ic_info, getString(R.string.analyze_pick)) {
                    uris.firstOrNull()?.let { viewModel.analyzeFile(it) }
                },
            ),
        )
    }

    private fun hasFileAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun openSettings(action: String) {
        startActivity(Intent(action, Uri.parse("package:$packageName")))
    }

    companion object {
        const val EXTRA_TAB = "tab"
        // Where each tab sits in the strip; both sides of Cloning share one place.
        private const val POSITION_SOURCES = 0
        private const val POSITION_CLONING = 1
        private const val POSITION_INSTALL = 2
        private const val POSITION_SPLIT = 3
        /** For each tab, its name and what it is for. */
        private val TAB_INFO = mapOf(
            MainTabs.SOURCES to (R.string.tab_sources to R.string.hint_tab_sources),
            MainTabs.APPS to (R.string.tab_apps to R.string.hint_tab_apps),
            MainTabs.CLONES to (R.string.cloning_clones to R.string.hint_tab_clones),
            MainTabs.INSTALL to (R.string.tab_install to R.string.hint_tab_install),
            MainTabs.SPLIT to (R.string.tab_split to R.string.hint_tab_split),
        )
        private val TAB_TITLES = listOf(R.string.tab_sources, R.string.tab_apps, R.string.tab_install, R.string.tab_split)

        // Many file managers report APKs as a generic binary.
        private val APK_MIME_TYPES = arrayOf("application/vnd.android.package-archive", "application/octet-stream")
    }
}
