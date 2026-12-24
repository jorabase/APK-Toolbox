package io.github.bl3xand.apkcloner.ui.clone

import android.content.DialogInterface
import android.graphics.drawable.BitmapDrawable
import io.github.bl3xand.apkcloner.data.CustomIcons
import io.github.bl3xand.apkcloner.ui.Messages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.ClonePackages
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.clone.build.IconBadger
import io.github.bl3xand.apkcloner.compat.versionCodeLong
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.databinding.SheetCloneBinding
import io.github.bl3xand.apkcloner.settings.AppSettings
import io.github.bl3xand.apkcloner.ui.apps.CloneState
import io.github.bl3xand.apkcloner.ui.apps.bind
import io.github.bl3xand.apkcloner.ui.confirm
import io.github.bl3xand.apkcloner.ui.expandFully
import io.github.bl3xand.apkcloner.ui.look
import io.github.bl3xand.apkcloner.ui.main.MainEvent
import io.github.bl3xand.apkcloner.ui.main.MainViewModel
import io.github.bl3xand.apkcloner.ui.show
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class CloneSheet : BottomSheetDialogFragment() {

    private var _binding: SheetCloneBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var settings: AppSettings

    // A generic type keeps the picker from rewriting the extension, which differs between a
    // single APK and an archive of splits.
    private val saveAs = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.cloning.saveResult(uri)
    }

    private val pickIcon = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val source = viewModel.cloning.selected
        val appContext = requireContext().applicationContext
        val firstPath = source?.apkPaths?.firstOrNull()
        val installed = firstPath != null && !firstPath.startsWith(appContext.cacheDir.path)
        viewLifecycleOwner.lifecycleScope.launch {
            val supported = withContext(Dispatchers.IO) {
                !installed || source == null || IconBadger(appContext).canUseCustomIcon(source.appInfo)
            }
            if (!supported) {
                if (!isAdded) return@launch
                // A vector icon cannot take a photo. Say so now instead of building a
                // clone that looks unchanged; the chosen mark style is used instead.
                requireContext().confirm(
                    getString(R.string.clone_custom_icon),
                    getString(R.string.clone_custom_icon_unsupported),
                    confirmText = getString(android.R.string.ok),
                    cancelText = null,
                )
                return@launch
            }
            val bitmap = withContext(Dispatchers.IO) { CustomIcons.decodeFromUri(appContext, uri) }
            if (bitmap != null && isAdded) {
                viewModel.cloning.customIcon = bitmap
                renderCustomIcon()
            }
        }
    }

    /** The style chips follow the badge switch and the controller's chosen style. */
    private fun renderStyleChips() {
        val options = binding.options
        options.groupBadgeStyle.isVisible = options.switchBadge.isChecked
        val checked = when (viewModel.cloning.badgeStyle) {
            BadgeStyle.RING -> options.chipStyleRing.id
            BadgeStyle.NUMBER -> options.chipStyleNumber.id
            BadgeStyle.LETTER -> options.chipStyleLetter.id
            else -> options.chipStyleDot.id
        }
        if (options.groupBadgeStyle.checkedChipId != checked) options.groupBadgeStyle.check(checked)
    }

    private fun renderCustomIcon() {
        val icon = viewModel.cloning.customIcon
        binding.options.buttonCustomIcon.setText(
            if (icon == null) R.string.clone_custom_icon else R.string.clone_custom_icon_chosen
        )
        if (icon != null) {
            binding.options.buttonCustomIcon.icon = BitmapDrawable(resources, icon)
        } else {
            binding.options.buttonCustomIcon.setIconResource(R.drawable.ic_label)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetCloneBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val source = viewModel.cloning.selected ?: return dismiss()

        // An APK picked from storage is not installed, so it has no settings page to open.
        val installed = source.apkPaths.firstOrNull()?.startsWith(requireContext().cacheDir.path) == false
        binding.appCard.bind(source, source.packageName.takeIf { installed })
        if (savedInstanceState == null) {
            val (packageName, name) = viewModel.cloning.suggest(source)
            binding.options.editPackage.setText(packageName)
            binding.options.editName.setText(name)
            // A clone is already there: this one is the next, and says which number it is.
            ClonePackages.numberOf(source.packageName, packageName)?.takeIf { it > 1 }?.let { number ->
                binding.options.layoutPackage.helperText = getString(R.string.clone_will_be_number, number)
            }
        }

        settings = AppSettings(requireContext())
        binding.options.switchBadge.isChecked = settings.cloneBadge
        binding.options.switchBadge.setOnCheckedChangeListener { _, checked ->
            settings.cloneBadge = checked
            renderStyleChips()
        }
        renderStyleChips()
        val styleChips = listOf(
            binding.options.chipStyleDot to BadgeStyle.DOT,
            binding.options.chipStyleRing to BadgeStyle.RING,
            binding.options.chipStyleNumber to BadgeStyle.NUMBER,
            binding.options.chipStyleLetter to BadgeStyle.LETTER,
        )
        styleChips.forEach { (chip, style) ->
            chip.setOnClickListener { viewModel.cloning.badgeStyle = style }
        }
        binding.options.editPackage.doAfterTextChanged {
            binding.options.layoutPackage.error = null
            renderConflict()
        }
        binding.buttonClone.setOnClickListener { startClone() }
        binding.buttonInstall.setOnClickListener { viewModel.cloning.installResult() }
        binding.options.buttonCustomIcon.setOnClickListener { pickIcon.launch("image/*") }
        binding.options.buttonCreateIcon.setOnClickListener {
            val initial = viewModel.cloning.customIconDesign
                ?: io.github.bl3xand.apkcloner.data.IconDesign(
                    text = source.label.take(1).uppercase().ifEmpty { "A" },
                )
            requireContext().showIconCreator(initial) { design, bitmap ->
                viewModel.cloning.customIconDesign = design
                viewModel.cloning.customIcon = bitmap
                renderCustomIcon()
            }
        }
        binding.options.buttonCustomIcon.setOnLongClickListener {
            val hadIcon = viewModel.cloning.customIcon != null
            viewModel.cloning.customIcon = null
            viewModel.cloning.customIconDesign = null
            renderCustomIcon()
            if (hadIcon) Messages.show(getString(R.string.clone_custom_icon_removed))
            true
        }
        renderCustomIcon()
        binding.options.buttonPermissions.setOnClickListener { pickPermissions(source) }
        binding.options.buttonPatches.setOnClickListener { pickPatches() }
        renderPermissions()
        renderPatches()
        binding.buttonSave.setOnClickListener { save() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.cloning.state.combine(viewModel.installing, ::Pair).collect { (state, installing) ->
                        render(state, installing)
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        if (event is MainEvent.Message) {
                            binding.textStatus.text = getString(event.text, event.argument)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        expandFully()
    }

    override fun onResume() {
        super.onResume()
        // The app in the way may have been removed in the meantime.
        renderConflict()
    }

    /**
     * Says so when the package the clone is to have is held by an app that is not a clone made
     * here: the system would refuse to install over it. That app can be removed from the card,
     * unless it is the very one being cloned.
     */
    private fun renderConflict(): Boolean {
        val binding = _binding ?: return false
        val target = binding.options.editPackage.text?.toString().orEmpty().trim()
        val conflict = viewModel.isTakenByOther(target)
        binding.notice.root.isVisible = conflict
        if (!conflict) return false
        binding.notice.look(trouble = true)
        binding.notice.textNotice.setText(R.string.clone_conflict)
        val source = viewModel.cloning.selected
        val isSource = source != null && source.packageName == target && source.apkPaths.firstOrNull()?.startsWith(requireContext().cacheDir.path) == false
        // Once the clone is built, the app it was made from is no longer needed for it.
        binding.notice.buttonNotice.isVisible = !isSource || viewModel.cloning.state.value is CloneState.Done
        binding.notice.buttonNotice.setText(R.string.clone_conflict_remove)
        binding.notice.buttonNotice.setOnClickListener {
            viewModel.uninstallTaken(target) {
                renderConflict()
                _binding?.let { render(viewModel.cloning.state.value, viewModel.installing.value) }
            }
        }
        return true
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        // Also called when the sheet is torn down for a rotation, where the result must survive.
        if (activity?.isChangingConfigurations != true) viewModel.cloning.discard()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun render(state: CloneState, installing: Boolean) {
        val running = state is CloneState.Running
        val done = state is CloneState.Done
        renderConflict()
        isCancelable = !running && !installing
        binding.options.layoutPackage.isEnabled = !running && !done
        binding.options.layoutName.isEnabled = !running && !done
        binding.options.switchBadge.isEnabled = !running && !done
        binding.options.groupBadgeStyle.isEnabled = !running && !done
        for (i in 0 until binding.options.groupBadgeStyle.childCount) {
            binding.options.groupBadgeStyle.getChildAt(i).isEnabled = !running && !done
        }
        binding.options.buttonCustomIcon.isEnabled = !running && !done
        binding.options.buttonPatches.isEnabled = !running && !done
        binding.options.buttonPermissions.isEnabled = !running && !done
        binding.buttonClone.isEnabled = !running
        binding.buttonClone.isVisible = !done
        binding.resultActions.isVisible = done
        // Over a clone that is already there this is an update - and nothing at all to do when
        // that clone already has the version just built.
        val target = binding.options.editPackage.text?.toString().orEmpty().trim()
        val installed = runCatching { requireContext().packageManager.getPackageInfo(target, 0) }.getOrNull()
        val sameVersion = installed != null && installed.versionCodeLong == viewModel.cloning.selected?.versionCode
        binding.buttonInstall.setText(if (installed != null) R.string.button_update else R.string.button_install)
        binding.buttonInstall.isEnabled = !installing && !sameVersion && !viewModel.isTakenByOther(target)
        binding.buttonSave.isEnabled = !installing
        binding.progress.isInvisible = !(running || installing)
        when (state) {
            CloneState.Idle -> Unit
            // While it runs the bar fills with the build's real progress; words are kept for how it ended.
            is CloneState.Running -> binding.progress.show(running, state.percent.toDouble())
            is CloneState.Failed -> binding.textStatus.text = getString(R.string.status_failed, state.message)
            // Left alone otherwise, so the outcome of an install or a save stays on screen.
            is CloneState.Done -> if (lastRunning || binding.textStatus.text.isEmpty()) binding.textStatus.setText(R.string.status_done)
        }
        val hadStatus = binding.textStatus.isVisible
        binding.textStatus.isVisible = binding.textStatus.text.isNotEmpty()
        // The line appears under everything else; it is brought into view when it does.
        if (binding.textStatus.isVisible && !hadStatus) binding.scroll.post { binding.scroll.fullScroll(View.FOCUS_DOWN) }
        lastRunning = running
    }

    private fun renderPermissions() {
        binding.options.buttonPermissions.text = requireContext().clonePermissionsLabel(viewModel.cloning.removedPermissions.size)
    }

    private fun pickPermissions(source: ApkSource) {
        val context = requireContext()
        val firstPath = source.apkPaths.firstOrNull() ?: return
        context.pickClonePermissions(context.requestedPermissionsOf(firstPath), viewModel.cloning.removedPermissions) { removed ->
            viewModel.cloning.removedPermissions = removed
            renderPermissions()
        }
    }

    private fun renderPatches() {
        val patches = requireContext().clonePatches()
        binding.options.buttonPatches.text = requireContext().clonePatchesLabel(viewModel.cloning.patches.size, patches.size)
    }

    private fun pickPatches() {
        val context = requireContext()
        context.pickClonePatches(context.clonePatches(), viewModel.cloning.patches) { chosen ->
            viewModel.cloning.patches = chosen
            renderPatches()
        }
    }

    /** Whether the previous render was still cloning, i.e. "Done" is news. */
    private var lastRunning = false

    private fun startClone() {
        val newPackage = binding.options.editPackage.text?.toString().orEmpty().trim()
        if (!CloneRequest.PACKAGE_NAME.matches(newPackage)) {
            binding.options.layoutPackage.error = getString(R.string.error_invalid_package)
            return
        }
        val newName = binding.options.editName.text?.toString().orEmpty().trim()
            .ifEmpty { viewModel.cloning.selected?.label.orEmpty() }
        viewModel.cloning.start(newPackage, newName, binding.options.switchBadge.isChecked, viewModel.cloning.patches)
    }

    private fun save() {
        val state = viewModel.cloning.state.value as? CloneState.Done ?: return
        val name = binding.options.editName.text?.toString().orEmpty().trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifEmpty { "clone" }
        saveAs.launch(if (state.apks.size == 1) "$name.apk" else "$name.apks")
    }

    companion object {
        const val TAG = "clone"
    }
}
