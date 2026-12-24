package io.github.bl3xand.apkcloner.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.R as AppCompatR
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.bl3xand.apkcloner.BuildConfig
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.clone.build.SigningKeys
import io.github.bl3xand.apkcloner.databinding.DialogKeyPasswordBinding
import io.github.bl3xand.apkcloner.databinding.SheetSettingsBinding
import io.github.bl3xand.apkcloner.install.PlayProtect
import io.github.bl3xand.apkcloner.install.methods.Root
import io.github.bl3xand.apkcloner.log.AppLog
import io.github.bl3xand.apkcloner.settings.AccentColor
import io.github.bl3xand.apkcloner.settings.AppLanguage
import io.github.bl3xand.apkcloner.settings.AppSettings
import io.github.bl3xand.apkcloner.settings.InstallMethod
import io.github.bl3xand.apkcloner.settings.ThemeMode
import io.github.bl3xand.apkcloner.shizuku.ShizukuBridge
import io.github.bl3xand.apkcloner.shizuku.ShizukuState
import io.github.bl3xand.apkcloner.sources.data.SourcesRepository
import io.github.bl3xand.apkcloner.data.AppBackup
import io.github.bl3xand.apkcloner.data.CloneLock
import io.github.bl3xand.apkcloner.sources.ui.PickItem
import io.github.bl3xand.apkcloner.sources.ui.SheetAction
import io.github.bl3xand.apkcloner.sources.ui.SourcesDialogs
import io.github.bl3xand.apkcloner.sources.ui.SourcesSettingsSheet
import io.github.bl3xand.apkcloner.sources.ui.showLogSheet
import io.github.bl3xand.apkcloner.ui.Messages
import io.github.bl3xand.apkcloner.ui.clone.askPinsAsync
import io.github.bl3xand.apkcloner.ui.dp
import io.github.bl3xand.apkcloner.ui.expandFully
import io.github.bl3xand.apkcloner.ui.showSheet
import io.github.bl3xand.apkcloner.update.AutoUpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class SettingsSheet : BottomSheetDialogFragment() {

    private var _binding: SheetSettingsBinding? = null
    private val binding get() = _binding!!
    private lateinit var settings: AppSettings

    // Scheduling waits for the answer: the first check starts right away, and a notification it
    // posts before the permission is granted would be lost.
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        context?.let(AutoUpdateWorker::schedule)
    }

    // Set once the user has answered Shizuku's prompt with "deny", to say so instead of just asking again.
    private var shizukuDenied = false

    private val keys by lazy { SigningKeys.get(requireContext()) }

    // A generic type keeps the picker from adding an extension of its own to the ".log" name.
    private val saveLogFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@registerForActivityResult
        val saved = runCatching {
            // The whole ring log, written on the app-log writer thread (AppLog.writeRingLogTo):
            // the copy never blocks the UI thread and a full history never sits in memory.
            (requireContext().contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination file")).use { AppLog.writeRingLogTo(it) }
        }
        saved.onFailure { AppLog.error("Saving the log failed", it) }
        Messages.show(getString(if (saved.isSuccess) R.string.status_saved else R.string.save_failed, saved.exceptionOrNull()?.message.orEmpty()))
    }

    private val importKeyFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) askPassword(R.string.key_import, withAlias = true) { password, alias ->
            keyAction(R.string.key_imported) {
                (requireContext().contentResolver.openInputStream(uri) ?: error("Cannot open key file")).use { keys.import(it, password, alias) }
            }
        }
    }

    // Held between asking for the password and the user picking where to write the file.
    private var exportPassword: CharArray? = null
    private val exportKeyFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { uri ->
        val password = exportPassword
        exportPassword = null
        if (uri != null && password != null) keyAction(R.string.key_exported) {
            (requireContext().contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination file")).use { keys.export(it, password) }
        }
    }

    private val createBackupFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val json = AppBackup.build(appContext)
                    (appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open backup destination")).use {
                        it.write(json.toByteArray())
                    }
                }.exceptionOrNull()
            }
            if (error == null) AppLog.info("Backup created") else AppLog.error("Creating backup failed", error)
            if (!isAdded) return@launch
            Messages.show(
                if (error == null) getString(R.string.backup_done)
                else getString(R.string.backup_failed, error.message ?: error.javaClass.simpleName),
            )
        }
    }

    private val restoreBackupFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            // Read and fully validate first: a bad file changes nothing.
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val text = (appContext.contentResolver.openInputStream(uri) ?: error("Cannot open backup file"))
                        .bufferedReader().use { it.readText() }
                    AppBackup.parse(text)
                }
            }
            if (!isAdded) return@launch
            parsed.onFailure { error ->
                AppLog.warn("Backup file rejected: ${error.message}")
                Messages.show(getString(R.string.backup_failed, error.message ?: error.javaClass.simpleName))
            }.onSuccess { backup ->
                fun restore(replace: Boolean) {
                    val previousTheme = settings.themeMode
                    val previousAccent = settings.accentColor
                    viewLifecycleOwner.lifecycleScope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { AppBackup.apply(appContext, backup, replace) }
                        }
                        if (!isAdded) return@launch
                        result.onSuccess { summary ->
                            Messages.show(getString(R.string.backup_restored, summary))
                            if (settings.themeMode != previousTheme) {
                                AppCompatDelegate.setDefaultNightMode(settings.themeMode.nightMode)
                            }
                            if (settings.accentColor != previousAccent) {
                                activity?.recreate()
                            } else {
                                render()
                            }
                        }.onFailure { error ->
                            AppLog.error("Restoring backup failed", error)
                            Messages.show(getString(R.string.backup_failed, error.message ?: error.javaClass.simpleName))
                        }
                    }
                }
                SourcesDialogs(requireContext()).showActions(
                    getString(
                        R.string.backup_choose,
                        "${backup.trackedApps} tracked · ${backup.iconStyles} icon styles · ${backup.customIcons} custom icons",
                    ),
                    listOf(
                        SheetAction(R.drawable.ic_add, getString(R.string.backup_merge)) { restore(false) },
                        SheetAction(R.drawable.ic_delete, getString(R.string.backup_replace), danger = true) { restore(true) },
                    ),
                )
            }
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        shizukuDenied = result != PackageManager.PERMISSION_GRANTED
        render()
    }
    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener { render() }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        settings = AppSettings(requireContext())
        val intervals = resources.getStringArray(R.array.check_intervals)

        binding.switchCheckUpdates.isChecked = settings.checkUpdates
        binding.switchAutoInstall.isChecked = settings.autoInstall
        binding.sliderInterval.valueTo = (AppSettings.CHECK_INTERVAL_DAYS.size - 1).toFloat()
        binding.sliderInterval.value = settings.checkInterval.toFloat()
        binding.sliderInterval.setLabelFormatter { intervals[it.toInt()] }
        binding.toggleMethod.check(
            if (settings.installMethod == InstallMethod.SHIZUKU) R.id.buttonMethodShizuku else R.id.buttonMethodStock
        )
        binding.toggleTheme.check(
            when (settings.themeMode) {
                ThemeMode.LIGHT -> R.id.buttonThemeLight
                ThemeMode.DARK -> R.id.buttonThemeDark
                ThemeMode.SYSTEM -> R.id.buttonThemeSystem
            }
        )

        binding.rowCheckUpdates.setOnClickListener { binding.switchCheckUpdates.toggle() }
        binding.switchCheckUpdates.setOnCheckedChangeListener { _, checked ->
            settings.checkUpdates = checked
            if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                AutoUpdateWorker.schedule(requireContext())
            }
            render()
        }
        binding.buttonCheckNow.setOnClickListener {
            AutoUpdateWorker.runNow(requireContext())
            Messages.show(getString(R.string.check_now_started))
        }
        binding.rowAutoInstall.setOnClickListener { binding.switchAutoInstall.toggle() }
        binding.switchAutoInstall.setOnCheckedChangeListener { _, checked ->
            settings.autoInstall = checked
            render()
        }
        binding.sliderInterval.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            settings.checkInterval = value.toInt()
            AutoUpdateWorker.schedule(requireContext())
            render()
        }
        binding.toggleMethod.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.installMethod = if (checkedId == R.id.buttonMethodShizuku) InstallMethod.SHIZUKU else InstallMethod.STOCK
            render()
        }
        binding.toggleTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.buttonThemeLight -> ThemeMode.LIGHT
                R.id.buttonThemeDark -> ThemeMode.DARK
                else -> ThemeMode.SYSTEM
            }
            if (mode == settings.themeMode) return@addOnButtonCheckedListener
            settings.themeMode = mode
            // AppCompat rebuilds the screens itself when the light or dark actually changes;
            // this sheet is restored with them, in the new theme.
            AppCompatDelegate.setDefaultNightMode(mode.nightMode)
        }
        renderAccentSwatches()

        binding.buttonKeyCreate.setOnClickListener {
            confirmKeyChange { keyAction(R.string.key_created) { keys.generate(KEY_COMMON_NAME) } }
        }
        binding.buttonKeyImport.setOnClickListener { confirmKeyChange { importKeyFile.launch(arrayOf("*/*")) } }
        binding.buttonKeyExport.setOnClickListener {
            askPassword(R.string.key_export, withAlias = false) { password, _ ->
                exportPassword = password
                exportKeyFile.launch(KEY_EXPORT_NAME)
            }
        }
        binding.buttonKeyReset.setOnClickListener { confirmKeyChange { keyAction(R.string.key_reset_done) { keys.reset() } } }

        // Rows that are a plain on/off value: the row toggles its switch, the switch stores it.
        fun bindSwitch(row: View, switch: MaterialSwitch, get: () -> Boolean, set: (Boolean) -> Unit) {
            switch.isChecked = get()
            row.setOnClickListener { if (switch.isEnabled) switch.toggle() }
            switch.setOnCheckedChangeListener { _, checked ->
                set(checked)
                render()
            }
        }
        bindSwitch(binding.rowCheckClones, binding.switchCheckClones, { settings.checkClones }, { settings.checkClones = it })
        bindSwitch(binding.rowCheckSources, binding.switchCheckSources, { settings.checkSources }, { settings.checkSources = it })
        // Kept with the tracked apps' own settings, which is where the check at start reads it.
        val sources = SourcesRepository.get(requireContext()).settings
        bindSwitch(binding.rowCheckOnStart, binding.switchCheckOnStart, { sources.checkOnStart }, { sources.checkOnStart = it })
        bindSwitch(binding.rowWifi, binding.switchWifi, { settings.wifiOnly }, { settings.wifiOnly = it })
        bindSwitch(binding.rowCharging, binding.switchCharging, { settings.chargingOnly }, { settings.chargingOnly = it })
        bindSwitch(binding.rowRoot, binding.switchRoot, { settings.useRoot }) { enabled ->
            settings.useRoot = enabled
            if (enabled) {
                // Asking right away brings up the grant prompt of the root manager.
                viewLifecycleOwner.lifecycleScope.launch {
                    val granted = withContext(Dispatchers.IO) { runCatching { Root.isAvailable() }.getOrDefault(false) }
                    if (!granted) {
                        // Without root the switch would only pretend; say so and turn it back off.
                        Messages.show(getString(R.string.root_not_granted))
                        _binding?.switchRoot?.isChecked = false
                    }
                }
            }
        }
        val language = AppLanguage.current()
        binding.buttonLanguage.text = if (language == AppLanguage.SYSTEM) getString(R.string.language_system) else language.ownName
        binding.buttonLanguage.setOnClickListener { pickLanguage(language) }
        binding.buttonShowLog.setOnClickListener {
            requireContext().showLogSheet(viewLifecycleOwner) { fileName ->
                saveLogFile.launch(fileName)
            }
        }
        binding.buttonBackupCreate.setOnClickListener { createBackupFile.launch("apk-toolbox-max-backup.json") }
        binding.buttonBackupRestore.setOnClickListener { restoreBackupFile.launch(arrayOf("application/json", "*/*")) }
        binding.buttonCloneLockSet.setOnClickListener { setClonePin(change = false) }
        binding.buttonCloneLockChange.setOnClickListener { setClonePin(change = true) }
        binding.buttonCloneLockRemove.setOnClickListener { removeClonePin() }
        // The app's own download/work cache, with its size; the Telegram session in the
        // cache is never touched, so signing in again is not needed after a clean.
        fun cacheDirs(): List<java.io.File> = listOfNotNull(
            requireContext().cacheDir, requireContext().externalCacheDir,
        )
        fun cacheSize(): Long = cacheDirs().sumOf { dir ->
            dir.listFiles()?.filter { it.name != "telegram" }
                ?.sumOf { file -> file.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
                ?: 0L
        }
        fun renderCacheSize() {
            viewLifecycleOwner.lifecycleScope.launch {
                val size = withContext(Dispatchers.IO) { cacheSize() }
                _binding?.buttonClearCache?.text = getString(
                    R.string.settings_clear_cache_with_size,
                    android.text.format.Formatter.formatShortFileSize(requireContext(), size),
                )
            }
        }
        renderCacheSize()
        binding.buttonClearCache.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val freed = withContext(Dispatchers.IO) {
                    val before = cacheSize()
                    cacheDirs().forEach { dir ->
                        dir.listFiles()?.filter { it.name != "telegram" }
                            ?.forEach { it.deleteRecursively() }
                    }
                    (before - cacheSize()).coerceAtLeast(0L)
                }
                if (isAdded) {
                    Messages.show(
                        getString(
                            R.string.settings_clear_cache_done,
                            android.text.format.Formatter.formatShortFileSize(requireContext(), freed),
                        ),
                    )
                    renderCacheSize()
                }
            }
        }
        binding.buttonSourcesSettings.setOnClickListener {
            if (parentFragmentManager.findFragmentByTag(SourcesSettingsSheet.TAG) == null) {
                SourcesSettingsSheet().show(parentFragmentManager, SourcesSettingsSheet.TAG)
            }
        }

        binding.textVersion.text = getString(R.string.settings_version, BuildConfig.VERSION_NAME)
        binding.buttonSource.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.source_url))))
        }

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
    }

    override fun onStart() {
        super.onStart()
        expandFully()
    }

    override fun onResume() {
        super.onResume()
        // Shizuku may have been started or stopped while we were away.
        render()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        _binding = null
    }

    /**
     * One circle per accent colour, the chosen one ringed and ticked. The default has no
     * colour of its own - it is whatever the system gives - so its circle is a colour wheel
     * of the others. Picking one rebuilds the activity, which is where the accent overlay
     * is applied; this sheet is restored with it and shows the new colour at once.
     */
    private fun renderAccentSwatches() {
        val context = requireContext()
        val row = binding.rowAccentSwatches
        row.removeAllViews()
        val chosen = settings.accentColor
        binding.textAccentName.setText(accentNameRes(chosen))
        for (accent in AccentColor.entries) {
            val selected = accent == chosen
            val circle = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (accent.swatch != 0) {
                        setColor(accent.swatch)
                    } else {
                        gradientType = GradientDrawable.SWEEP_GRADIENT
                        val wheel = AccentColor.entries.mapNotNull { it.swatch.takeIf { color -> color != 0 } }
                        colors = (wheel + wheel.first()).toIntArray()
                    }
                    setStroke(
                        context.dp(if (selected) 3 else 1),
                        MaterialColors.getColor(
                            binding.root,
                            if (selected) MaterialR.attr.colorOnSurface else MaterialR.attr.colorOutlineVariant,
                        ),
                    )
                }
            }
            val cell = FrameLayout(context).apply {
                contentDescription = getString(accentNameRes(accent))
                isClickable = true
                isFocusable = true
                isSelected = selected
                val ripple = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
                    background = context.getDrawable(ripple.resourceId)
                }
                addView(circle, FrameLayout.LayoutParams(context.dp(36), context.dp(36), Gravity.CENTER))
                if (selected) {
                    addView(
                        ImageView(context).apply { setImageResource(R.drawable.ic_check) },
                        FrameLayout.LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER),
                    )
                }
                setOnClickListener {
                    if (accent == settings.accentColor) return@setOnClickListener
                    settings.accentColor = accent
                    activity?.recreate()
                }
            }
            row.addView(cell, LinearLayout.LayoutParams(0, context.dp(48), 1f))
        }
    }

    @StringRes
    private fun accentNameRes(accent: AccentColor): Int = when (accent) {
        AccentColor.DEFAULT -> R.string.accent_default
        AccentColor.TEAL -> R.string.accent_teal
        AccentColor.ORANGE -> R.string.accent_orange
        AccentColor.BLUE -> R.string.accent_blue
        AccentColor.PURPLE -> R.string.accent_purple
        AccentColor.PINK -> R.string.accent_pink
        AccentColor.GREEN -> R.string.accent_green
    }

    private fun render() {
        val binding = _binding ?: return
        renderKey()
        renderCloneLock()
        val intervals = resources.getStringArray(R.array.check_intervals)
        val checking = settings.checkUpdates
        binding.sliderInterval.isEnabled = checking
        binding.textInterval.isEnabled = checking
        binding.rowAutoInstall.isEnabled = checking
        binding.textAutoInstall.isEnabled = checking
        binding.switchAutoInstall.isEnabled = checking
        for ((text, switch) in listOf(
            binding.textCheckClones to binding.switchCheckClones,
            binding.textCheckSources to binding.switchCheckSources,
            binding.textWifi to binding.switchWifi,
            binding.textCharging to binding.switchCharging,
        )) {
            text.isEnabled = checking
            switch.isEnabled = checking
        }
        binding.textInterval.text = getString(R.string.settings_check_interval, intervals[settings.checkInterval])

        if (settings.installMethod == InstallMethod.SHIZUKU) {
            when (ShizukuBridge.state()) {
                ShizukuState.READY ->
                    showStatus(ok = true, R.string.shizuku_granted, R.string.shizuku_granted_description)
                ShizukuState.NOT_RUNNING ->
                    showStatus(ok = false, R.string.shizuku_not_running_title, R.string.shizuku_not_running)
                ShizukuState.NO_PERMISSION -> showStatus(
                    ok = false,
                    title = if (shizukuDenied) R.string.shizuku_denied else R.string.shizuku_title,
                    description = R.string.shizuku_description,
                    action = R.string.button_grant_shizuku,
                ) { ShizukuBridge.requestPermission(SHIZUKU_REQUEST_CODE) }
            }
        } else {
            when (PlayProtect.isEnabled(requireContext())) {
                false -> showStatus(ok = true, R.string.play_protect_off_title, R.string.play_protect_off_description)
                true -> showStatus(
                    ok = false, R.string.play_protect_on_title, R.string.play_protect_on_description,
                    R.string.settings_play_protect_button, ::openPlayProtect,
                )
                null -> showStatus(
                    ok = false, R.string.play_protect_unknown_title, R.string.play_protect_on_description,
                    R.string.settings_play_protect_button, ::openPlayProtect,
                )
            }
        }
    }

    /** The PIN lock section: set when there is none, change or remove when there is one. */
    private fun renderCloneLock() {
        val binding = _binding ?: return
        val set = CloneLock.isSet(requireContext())
        binding.textCloneLockStatus.setText(
            if (set) R.string.clone_lock_status_on else R.string.clone_lock_status_off,
        )
        binding.buttonCloneLockSet.isVisible = !set
        binding.buttonCloneLockChange.isVisible = set
        binding.buttonCloneLockRemove.isVisible = set
    }

    /**
     * Sets the PIN, or changes it after the current one is proved. The new PIN is typed
     * twice; a mismatch or a PIN that is not 4-8 digits is said and asked again, and
     * nothing is stored until both entries agree. The PIN itself is never logged.
     */
    private fun setClonePin(change: Boolean) {
        val context = requireContext()
        val appContext = context.applicationContext
        val hints = if (change) {
            listOf(R.string.clone_lock_current, R.string.clone_lock_new, R.string.clone_lock_confirm_pin)
        } else {
            listOf(R.string.clone_lock_new, R.string.clone_lock_confirm_pin)
        }
        context.askPinsAsync(
            getString(if (change) R.string.clone_lock_change else R.string.clone_lock_set),
            getString(R.string.clone_lock_note),
            hints,
            getString(android.R.string.ok),
            check = { pins ->
                val current = if (change) pins[0] else null
                val new = pins[pins.size - 2]
                val again = pins[pins.size - 1]
                when {
                    current != null && !CloneLock.verify(appContext, current) -> R.string.clone_lock_wrong
                    !CloneLock.isValidPin(new) -> R.string.clone_lock_invalid
                    new != again -> R.string.clone_lock_mismatch
                    else -> {
                        CloneLock.set(appContext, new)
                        null
                    }
                }
            },
            onDone = { errorRes ->
                if (!isAdded) return@askPinsAsync true
                if (errorRes != null) {
                    Messages.show(getString(errorRes))
                    false
                } else {
                    AppLog.info("Clone PIN lock ${if (change) "changed" else "set"}")
                    Messages.show(getString(R.string.clone_lock_saved))
                    renderCloneLock()
                    true
                }
            },
        )
    }

    /** Removes the PIN, after the current one is proved. */
    private fun removeClonePin() {
        val context = requireContext()
        val appContext = context.applicationContext
        context.askPinsAsync(
            getString(R.string.clone_lock_remove),
            getString(R.string.clone_lock_note),
            listOf(R.string.clone_lock_current),
            getString(android.R.string.ok),
            check = { pins -> CloneLock.verify(appContext, pins.first()) },
            onDone = { ok ->
                if (!isAdded) return@askPinsAsync true
                if (!ok) {
                    Messages.show(getString(R.string.clone_lock_wrong))
                    false
                } else {
                    CloneLock.clear(appContext)
                    AppLog.info("Clone PIN lock removed")
                    Messages.show(getString(R.string.clone_lock_removed))
                    renderCloneLock()
                    true
                }
            },
        )
    }

    private fun renderKey() {
        val binding = _binding ?: return
        val custom = keys.custom
        binding.rowKeyCustom.isVisible = custom != null
        if (custom == null) {
            binding.textKeyTitle.setText(R.string.key_bundled_title)
            binding.textKeyDescription.setText(R.string.key_bundled_description)
        } else {
            binding.textKeyTitle.setText(R.string.key_custom_title)
            binding.textKeyDescription.text = getString(
                R.string.key_custom_description,
                custom.certificate.subjectX500Principal.name,
                custom.fingerprint.take(FINGERPRINT_PREVIEW),
            )
        }
    }

    /** Replacing a key of the user's own strands whatever was signed with it, so ask first. */
    private fun confirmKeyChange(action: () -> Unit) {
        if (keys.custom == null) return action()
        requireContext().showSheet(
            getString(R.string.key_replace_title), getString(R.string.key_replace_message),
            positive = getString(R.string.key_replace_confirm), negative = getString(android.R.string.cancel),
        ) {
            action()
            true
        }
    }

    private fun askPassword(title: Int, withAlias: Boolean, onEntered: (CharArray, String) -> Unit) {
        val dialog = DialogKeyPasswordBinding.inflate(layoutInflater)
        dialog.layoutAlias.isVisible = withAlias
        requireContext().showSheet(
            getString(title), content = dialog.root,
            positive = getString(android.R.string.ok), negative = getString(android.R.string.cancel),
        ) {
            onEntered(dialog.editPassword.text.toString().toCharArray(), dialog.editAlias.text.toString().trim())
            true
        }
    }

    /** Key operations touch the keystore and the disk; keep them off the main thread. */
    /** Every language is offered under its own name, so that it can be found from any other. */
    private fun pickLanguage(current: AppLanguage) {
        viewLifecycleOwner.lifecycleScope.launch {
            val items = AppLanguage.entries.map {
                PickItem(
                    it.name, if (it == AppLanguage.SYSTEM) getString(R.string.language_system) else it.ownName, "",
                    badge = null, current = it == current,
                )
            }
            val chosen = SourcesDialogs(requireContext()).pickFromList(getString(R.string.settings_language), items, filterable = false)
                ?.firstOrNull() ?: return@launch
            if (chosen != current.name) AppLanguage.valueOf(chosen).apply()
        }
    }

    private fun keyAction(success: Int, action: () -> Unit) {
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) { runCatching(action).exceptionOrNull() }
            val message = if (error == null) getString(success)
            else getString(R.string.key_failed, error.message ?: error.javaClass.simpleName)
            if (error == null) AppLog.info("Signing key: $message") else AppLog.error("Signing key action failed", error)
            Messages.show(message)
            renderKey()
        }
    }

    /**
     * The one card under the method switch. [ok] tints it as "nothing left to do"; otherwise it
     * explains what is in the way and, with [action], offers the way out.
     */
    private fun showStatus(
        ok: Boolean,
        @StringRes title: Int,
        @StringRes description: Int,
        @StringRes action: Int? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val binding = _binding ?: return
        val accent = MaterialColors.getColor(
            binding.root,
            if (ok) AppCompatR.attr.colorPrimary else MaterialR.attr.colorOnSurfaceVariant,
        )
        binding.cardStatus.strokeColor =
            if (ok) accent else MaterialColors.getColor(binding.root, MaterialR.attr.colorOutlineVariant)
        binding.imageStatus.setImageResource(if (ok) R.drawable.ic_check_circle else R.drawable.ic_info)
        binding.imageStatus.imageTintList = ColorStateList.valueOf(accent)
        binding.textStatusTitle.setText(title)
        binding.textStatusDescription.setText(description)
        binding.buttonStatusAction.isVisible = action != null
        if (action != null) binding.buttonStatusAction.setText(action)
        binding.buttonStatusAction.setOnClickListener { onAction?.invoke() }
    }

    private fun openPlayProtect() {
        // Not a public entry point: fall back to the general security settings if it is missing.
        runCatching { startActivity(Intent().setClassName("com.google.android.gms", PLAY_PROTECT_SETTINGS)) }
            .onFailure { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
    }

    companion object {
        const val TAG = "settings"
        private const val SHIZUKU_REQUEST_CODE = 1001
        private const val KEY_COMMON_NAME = "APK Toolbox user"
        private const val KEY_EXPORT_NAME = "apk-toolbox-key.p12"
        private const val FINGERPRINT_PREVIEW = 23
        private const val PLAY_PROTECT_SETTINGS = "com.google.android.gms.security.settings.VerifyAppsSettingsActivity"
    }
}
