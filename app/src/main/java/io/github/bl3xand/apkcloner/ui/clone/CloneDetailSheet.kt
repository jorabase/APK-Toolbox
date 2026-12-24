package io.github.bl3xand.apkcloner.ui.clone

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.data.CloneBackup
import io.github.bl3xand.apkcloner.data.CloneInfo
import io.github.bl3xand.apkcloner.databinding.SheetCloneDetailBinding
import io.github.bl3xand.apkcloner.sources.model.SettingKeys
import io.github.bl3xand.apkcloner.sources.ui.SourcesViewModel
import io.github.bl3xand.apkcloner.ui.Messages
import io.github.bl3xand.apkcloner.ui.apps.bind
import android.text.InputType
import android.view.Gravity
import com.google.android.material.R as MaterialR
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.bl3xand.apkcloner.ui.apps.AppActions
import io.github.bl3xand.apkcloner.ui.confirm
import io.github.bl3xand.apkcloner.ui.toast
import io.github.bl3xand.apkcloner.ui.main.MainActivity
import io.github.bl3xand.apkcloner.ui.main.MainViewModel
import io.github.bl3xand.apkcloner.ui.show
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CloneDetailSheet : BottomSheetDialogFragment() {

    private var _binding: SheetCloneDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    /** A clone that a source keeps current is updated and changed through the tracked apps. */
    private val sources: SourcesViewModel by activityViewModels()

    /** The clone this sheet is for, once rendered; the picker rebuilds it with the picture. */
    private var currentClone: CloneInfo? = null

    private val pickIcon = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val clone = currentClone ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val appContext = requireContext().applicationContext
        val originalInfo = clone.original?.appInfo
        viewLifecycleOwner.lifecycleScope.launch {
            val supported = withContext(Dispatchers.IO) {
                originalInfo == null ||
                    io.github.bl3xand.apkcloner.clone.build.IconBadger(appContext).canUseCustomIcon(originalInfo)
            }
            if (!supported) {
                if (!isAdded) return@launch
                // A vector icon cannot take a photo: say so instead of rebuilding a
                // clone that looks unchanged. The mark styles below always work.
                requireContext().confirm(
                    getString(R.string.clone_custom_icon),
                    getString(R.string.clone_custom_icon_unsupported),
                    confirmText = getString(android.R.string.ok),
                    cancelText = null,
                )
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                val bitmap = io.github.bl3xand.apkcloner.data.CustomIcons.decodeFromUri(appContext, uri)
                    ?: return@withContext false
                try {
                    io.github.bl3xand.apkcloner.data.CustomIcons.save(appContext, clone.app.packageName, bitmap)
                    true
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
            if (saved && isAdded) rebuild(clone)
        }
    }

    private val exportSingleAs = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val clone = currentClone ?: return@registerForActivityResult
        if (uri != null) viewModel.splits.exportSingleApp(clone.app, uri)
    }

    // The clone as a small JSON file, saved where the user picks - the same SAF pattern as
    // the whole-app backup in Settings. It holds how the clone is made, never its data.
    private val createCloneBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val clone = currentClone ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val json = CloneBackup.build(appContext, clone)
                    (appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open backup destination")).use {
                        it.write(json.toByteArray())
                    }
                }.exceptionOrNull()
            }
            if (error == null) {
                io.github.bl3xand.apkcloner.log.AppLog.info("Clone backup created: ${clone.app.packageName}")
            } else {
                io.github.bl3xand.apkcloner.log.AppLog.error("Creating clone backup failed", error)
            }
            if (!isAdded) return@launch
            Messages.show(
                if (error == null) getString(R.string.clone_backup_done)
                else getString(R.string.clone_backup_failed, error.message ?: error.javaClass.simpleName),
            )
        }
    }

    /** Builds the clone again so a changed icon takes effect, data kept. */
    private fun rebuild(clone: CloneInfo) {
        val tracked = clone.tracked
        if (tracked != null) sources.obtain(listOf(tracked.app.id)) else viewModel.updateClone(clone)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetCloneDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val packageName = requireArguments().getString(ARG_PACKAGE).orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.uiState, sources.repo.downloads, sources.lookingUp, ::Triple).collect { (state, downloads, lookingUp) ->
                    // Looked up on every change so the versions refresh right after an update,
                    // and the sheet goes away once the clone has been uninstalled.
                    val clone = state.clones.firstOrNull { it.app.packageName == packageName }
                    if (clone == null) dismiss()
                    else render(clone, state.updatingClone, state.uninstallingClone, working = clone.tracked?.app?.id in downloads || packageName in lookingUp)
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun render(clone: CloneInfo, updating: String?, uninstalling: String?, working: Boolean) {
        currentClone = clone
        val busy = updating == clone.app.packageName || uninstalling == clone.app.packageName || working
        val missing = getString(R.string.detail_not_installed)
        val context = requireContext()
        val tracked = clone.tracked

        binding.appCard.bind(clone.app, clone.app.packageName)
        binding.textOriginal.text = clone.original?.let { "${it.label}\n${it.packageName}" } ?: clone.originalPackage
        binding.textCloneVersion.text = clone.app.versionName.orEmpty()
        // What the clone is rebuilt from when there is something newer: a source, or the installed app.
        binding.textUpdatedFrom.setText(if (clone.original != null) R.string.detail_from_original else R.string.detail_from_nothing)
        tracked?.let { binding.textUpdatedFrom.text = it.sourceName() }
        binding.textOriginalVersionTitle.setText(if (tracked != null) R.string.detail_latest_version else R.string.detail_original_version)
        binding.textOriginalVersion.text = tracked?.app?.latestVersion ?: clone.original?.let { it.versionName.orEmpty() } ?: missing

        val storageMeta = AppActions.formatStorageMeta(context, clone.app)
        binding.dividerStorage.isVisible = storageMeta != null
        binding.rowStorage.isVisible = storageMeta != null
        if (storageMeta != null) binding.textStorageInfo.text = storageMeta

        val hasNote = clone.note.isNotBlank()
        binding.dividerNote.isVisible = hasNote
        binding.rowNote.isVisible = hasNote
        if (hasNote) binding.textCloneNote.text = clone.note

        // Shows what the clone was built without, so it is not a mystery later why something is off.
        val removed = tracked?.app?.cloneRemovedPermissions ?: clone.removedPermissions
        binding.dividerPermissions.isVisible = removed.isNotEmpty()
        binding.rowPermissions.isVisible = removed.isNotEmpty()
        if (removed.isNotEmpty()) binding.textPermissions.text = removed.sorted().joinToString("\n") { it.substringAfterLast('.') }

        // The same editor as when the clone was made. A change is applied by building the clone
        // again and installing it over itself, so the data is kept. Needs something to build from.
        val original = clone.original
        binding.permissions.buttonPermissions.text = context.clonePermissionsLabel(removed.size)
        binding.permissions.buttonPermissions.isEnabled = clone.canRebuild && !busy
        binding.permissions.buttonPermissions.setOnClickListener {
            if (tracked != null) {
                sources.clonePermissions(tracked.app.id) { id, requested ->
                    val app = sources.repo.entry(id)?.app ?: return@clonePermissions
                    context.pickClonePermissions(requested, app.cloneRemovedPermissions, fresh = app.cloneNewPermissions) {
                        sources.setClonePermissions(id, it, requested)
                    }
                }
            } else if (original != null) {
                val basePath = original.apkPaths.firstOrNull() ?: return@setOnClickListener
                context.pickClonePermissions(context.requestedPermissionsOf(basePath), removed) { viewModel.setClonePermissions(clone, it) }
            }
        }
        binding.permissions.buttonResetPermissions.isVisible = removed.isNotEmpty()
        binding.permissions.buttonResetPermissions.isEnabled = clone.canRebuild && !busy
        binding.permissions.buttonResetPermissions.setOnClickListener {
            if (tracked != null) sources.setClonePermissions(tracked.app.id, emptySet(), tracked.app.cloneRequestedPermissions)
            else viewModel.setClonePermissions(clone, emptySet())
        }
        // The patches the clone was built with, shown and changed the same way as permissions:
        // the tracked app's set for a clone a source keeps current, what the APK records otherwise.
        val patches = tracked?.app?.clonePatches ?: clone.patches
        binding.permissions.buttonPatches.text = context.clonePatchesLabel(patches.size, context.clonePatches().size)
        binding.permissions.buttonPatches.isEnabled = clone.canRebuild && !busy
        binding.permissions.buttonPatches.setOnClickListener {
            context.pickClonePatches(context.clonePatches(), patches) { chosen ->
                if (tracked != null) sources.setClonePatches(tracked.app.id, chosen)
                else if (original != null) viewModel.setClonePatches(clone, chosen)
            }
        }
        // What the last build could not apply: the identity patch is dead without the original's
        // certificate, and a page that counts it as on would lie. The note stays until a build
        // that applies everything - a rebuild from a release whose certificate can be read.
        val notApplied = clone.patchesNotApplied
        binding.permissions.textPatchesNotApplied.isVisible = notApplied.isNotEmpty()
        if (notApplied.isNotEmpty()) {
            val names = context.clonePatches().associate { it.id to it.label }
            binding.permissions.textPatchesNotApplied.text =
                context.getString(R.string.clone_patches_not_applied, notApplied.sorted().joinToString { names[it] ?: it })
        }
        // A clone lives on what it is rebuilt from. One that has only an installed original - an
        // app from Google Play, say - can be handed to a source that carries the same app, and
        // then goes on being updated when the original is gone.
        val customIcon = io.github.bl3xand.apkcloner.data.CustomIcons.loadPreview(context, clone.app.packageName)
        binding.buttonCustomIcon.setText(
            if (customIcon == null) R.string.clone_custom_icon else R.string.clone_custom_icon_chosen
        )
        if (customIcon != null) binding.buttonCustomIcon.icon = BitmapDrawable(resources, customIcon)
        else binding.buttonCustomIcon.setIconResource(R.drawable.ic_label)
        binding.buttonCustomIcon.isEnabled = clone.canRebuild && !busy
        binding.buttonCustomIcon.setOnClickListener { pickIcon.launch("image/*") }
        binding.buttonCreateIcon.isEnabled = clone.canRebuild && !busy
        binding.buttonCreateIcon.setOnClickListener {
            val initial = io.github.bl3xand.apkcloner.data.IconDesigns.load(context, clone.app.packageName)
                ?: io.github.bl3xand.apkcloner.data.IconDesign(
                    text = clone.app.label.take(1).uppercase().ifEmpty { "A" },
                )
            context.showIconCreator(initial) { design, bitmap ->
                io.github.bl3xand.apkcloner.data.CustomIcons.save(context, clone.app.packageName, bitmap)
                io.github.bl3xand.apkcloner.data.IconDesigns.save(context, clone.app.packageName, design)
                rebuild(clone)
            }
        }
        binding.buttonCustomIcon.setOnLongClickListener {
            val hadIcon = io.github.bl3xand.apkcloner.data.CustomIcons.loadPreview(context, clone.app.packageName) != null
            io.github.bl3xand.apkcloner.data.CustomIcons.delete(context, clone.app.packageName)
            io.github.bl3xand.apkcloner.data.IconDesigns.delete(context, clone.app.packageName)
            if (hadIcon) Messages.show(getString(R.string.clone_custom_icon_removed))
            rebuild(clone)
            true
        }
        // The mark style: picking one saves it, drops any photo (the photo would otherwise
        // win) and rebuilds the clone with the mark, data kept.
        val storedStyle = io.github.bl3xand.apkcloner.data.IconStyles.load(context, clone.app.packageName)
        val effectiveStyle = storedStyle
            ?: if (clone.badged) io.github.bl3xand.apkcloner.clone.BadgeStyle.DOT
            else io.github.bl3xand.apkcloner.clone.BadgeStyle.NONE
        val checkedChip = when (effectiveStyle) {
            io.github.bl3xand.apkcloner.clone.BadgeStyle.NONE -> binding.chipStyleNone.id
            io.github.bl3xand.apkcloner.clone.BadgeStyle.RING -> binding.chipStyleRing.id
            io.github.bl3xand.apkcloner.clone.BadgeStyle.NUMBER -> binding.chipStyleNumber.id
            io.github.bl3xand.apkcloner.clone.BadgeStyle.LETTER -> binding.chipStyleLetter.id
            io.github.bl3xand.apkcloner.clone.BadgeStyle.DOT -> binding.chipStyleDot.id
        }
        if (binding.groupBadgeStyle.checkedChipId != checkedChip) binding.groupBadgeStyle.check(checkedChip)
        val styleChips = listOf(
            binding.chipStyleNone to io.github.bl3xand.apkcloner.clone.BadgeStyle.NONE,
            binding.chipStyleDot to io.github.bl3xand.apkcloner.clone.BadgeStyle.DOT,
            binding.chipStyleRing to io.github.bl3xand.apkcloner.clone.BadgeStyle.RING,
            binding.chipStyleNumber to io.github.bl3xand.apkcloner.clone.BadgeStyle.NUMBER,
            binding.chipStyleLetter to io.github.bl3xand.apkcloner.clone.BadgeStyle.LETTER,
        )
        styleChips.forEach { (chip, style) ->
            chip.isEnabled = clone.canRebuild && !busy
            chip.setOnClickListener {
                if (style == effectiveStyle && customIcon == null) return@setOnClickListener
                io.github.bl3xand.apkcloner.data.IconStyles.save(context, clone.app.packageName, style)
                io.github.bl3xand.apkcloner.data.CustomIcons.delete(context, clone.app.packageName)
                io.github.bl3xand.apkcloner.data.IconDesigns.delete(context, clone.app.packageName)
                rebuild(clone)
            }
        }
        binding.buttonShowTracked.isVisible = tracked != null
        binding.buttonShowTracked.setOnClickListener {
            val id = tracked?.app?.id ?: return@setOnClickListener
            dismiss()
            (activity as? MainActivity)?.showTrackedApp(id)
        }
        binding.buttonTrack.isVisible = tracked == null
        binding.buttonTrack.isEnabled = !busy
        binding.buttonTrack.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                if (context.confirm(getString(R.string.clone_track), getString(R.string.clone_track_message))) {
                    sources.trackClone(clone.originalPackage, clone.app.packageName)
                }
            }
        }

        // Another clone of the same original: a form prefilled with the next free number,
        // its name, package and icon mark all editable. Built from the installed original;
        // without one there is nothing to build it from here, and that is said instead of
        // failing silently.
        binding.buttonMakeAnother.isEnabled = !busy
        binding.buttonMakeAnother.setOnClickListener {
            val original = clone.original
            if (original == null) {
                viewLifecycleOwner.lifecycleScope.launch {
                    context.confirm(
                        getString(R.string.clone_another),
                        getString(R.string.clone_another_no_original),
                        confirmText = getString(android.R.string.ok),
                        cancelText = null,
                    )
                }
            } else {
                context.showAnotherCloneForm(clone.originalPackage, original.label, emptySet()) { name, target, style ->
                    viewModel.makeAnotherClone(clone, name, target, style)
                }
            }
        }

        // This clone as one .apk, and what is inside it. Exporting never rebuilds the
        // clone, so it stays available even when there is nothing to rebuild from.
        binding.buttonExportSingle.isEnabled = !busy
        binding.buttonExportSingle.setOnClickListener {
            val fileName = clone.app.label.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "app" }
            exportSingleAs.launch(listOfNotNull(fileName, clone.app.versionName).joinToString("_") + ".apk")
        }
        binding.buttonShareSingle.isEnabled = !busy
        binding.buttonShareSingle.setOnClickListener { viewModel.splits.shareSingleApp(clone.app) }
        binding.buttonAnalyze.isEnabled = !busy
        binding.buttonAnalyze.setOnClickListener {
            io.github.bl3xand.apkcloner.ui.analyze.AnalyzeSheet
                .showInstalled(parentFragmentManager, clone.app.packageName)
        }

        binding.buttonCloneNote.setOnClickListener {
            val layout = TextInputLayout(context, null, MaterialR.attr.textInputOutlinedStyle).apply {
                hint = getString(R.string.clone_note_hint)
            }
            val edit = TextInputEditText(layout.context).apply {
                setText(clone.note)
                minLines = 2
                maxLines = 5
                gravity = Gravity.TOP or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                filters = arrayOf(android.text.InputFilter.LengthFilter(1000))
            }
            layout.addView(edit)
            viewLifecycleOwner.lifecycleScope.launch {
                if (context.confirm(getString(R.string.clone_note), view = layout)) {
                    val updated = edit.text?.toString().orEmpty().trim()
                    viewModel.setCloneNote(clone, updated)
                    context.toast(getString(if (updated.isEmpty()) R.string.clone_note_cleared else R.string.clone_note_saved))
                }
            }
        }
        binding.buttonOpenSystemInfo.setOnClickListener { AppActions.openSystemAppInfo(context, clone.app.packageName) }
        binding.buttonCopyPackage.setOnClickListener { AppActions.copyToClipboard(context, clone.app.label, clone.app.packageName) }

        // How this clone is made, as one small file to recreate it from later. Available
        // even with nothing to rebuild from: the file describes the clone, it is not one.
        binding.buttonCloneBackup.isEnabled = !busy
        binding.buttonCloneBackup.setOnClickListener {
            val fileName = clone.app.packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            createCloneBackup.launch("$fileName-clone-backup.json")
        }

        binding.switchNoUpdates.isVisible = true
        binding.switchNoUpdates.setOnCheckedChangeListener(null)
        binding.switchNoUpdates.isChecked = clone.frozen
        binding.switchNoUpdates.isEnabled = !busy
        binding.switchNoUpdates.setOnCheckedChangeListener { _, on ->
            // A clone that a source keeps current has the setting there, with the tracked app.
            if (tracked != null) sources.update(listOf(tracked.app.id)) { it.withSetting(SettingKeys.NO_UPDATES, on) }
            else viewModel.setCloneFrozen(clone, on)
        }

        binding.actions.progress.show(
            busy,
            // The percent of a rebuild in progress; null (plain "working on it") for the rest.
            viewModel.rebuildPercent?.toDouble()?.takeIf { updating == clone.app.packageName },
        )
        binding.actions.buttonUpdate.isEnabled = clone.updateAvailable && !busy
        binding.actions.buttonDelete.isEnabled = !busy
        binding.actions.buttonUpdate.setOnClickListener {
            if (tracked != null) sources.obtain(listOf(tracked.app.id)) else viewModel.updateClone(clone)
        }
        // The system asks for confirmation; progress shows for the whole wait and the card closes
        // once the clone is gone.
        binding.actions.buttonDelete.setOnClickListener { viewModel.uninstallClone(clone) }
    }

    companion object {
        const val TAG = "clone-detail"
        private const val ARG_PACKAGE = "package"

        fun newInstance(clone: CloneInfo) = newInstance(clone.app.packageName)

        fun newInstance(packageName: String) = CloneDetailSheet().apply { arguments = bundleOf(ARG_PACKAGE to packageName) }
    }
}
