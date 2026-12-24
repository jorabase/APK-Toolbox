package io.github.bl3xand.apkcloner.ui.analyze

import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.appcompat.R as AppCompatR
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.analyze.ApkAnalysis
import io.github.bl3xand.apkcloner.analyze.ApkAnalyzer
import io.github.bl3xand.apkcloner.databinding.SheetAnalyzeBinding
import io.github.bl3xand.apkcloner.ui.AppIcons
import io.github.bl3xand.apkcloner.ui.apps.bind
import io.github.bl3xand.apkcloner.ui.expandFully
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What an APK says about itself, without installing it: an installed app or clone by package
 * name, or a picked .apk/.apks file that was copied into the cache first.
 */
class AnalyzeSheet : BottomSheetDialogFragment() {

    private var _binding: SheetAnalyzeBinding? = null
    private val binding get() = _binding!!
    private var tempPreview: File? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetAnalyzeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val packageName = requireArguments().getString(ARG_PACKAGE)
        val path = requireArguments().getString(ARG_PATH)
        val name = requireArguments().getString(ARG_NAME).orEmpty()
        binding.appCard.bind(getString(R.string.analyze_title), name.ifEmpty { packageName.orEmpty() }, null, null)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (packageName != null) ApkAnalyzer.installed(appContext, packageName)
                    else ApkAnalyzer.file(appContext, File(path.orEmpty()), name)
                }
            }
            if (_binding == null) {
                result.getOrNull()?.tempPreview?.delete()
                return@launch
            }
            binding.progress.isVisible = false
            result.fold(
                {
                    tempPreview = it.tempPreview
                    render(it)
                },
                {
                    binding.textDetails.text =
                        getString(R.string.analyze_failed, it.message ?: it.javaClass.simpleName)
                },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        expandFully()
    }

    override fun onDestroyView() {
        tempPreview?.delete()
        tempPreview = null
        super.onDestroyView()
        _binding = null
    }

    private fun render(analysis: ApkAnalysis) {
        val context = requireContext()
        val unknown = getString(R.string.analyze_unknown)
        binding.appCard.bind(
            analysis.label,
            listOfNotNull(analysis.packageName, analysis.versionName).joinToString(" · "),
            analysis.appInfo?.let { AppIcons.load(context.packageManager, it) },
            analysis.installedPackage,
        )
        fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
        val lines = ArrayList<String>()
        lines += "${getString(R.string.analyze_package)}: ${analysis.packageName ?: unknown}"
        lines += "${getString(R.string.analyze_version)}: " +
            "${analysis.versionName ?: unknown} (${analysis.versionCode})"
        lines += "${getString(R.string.analyze_size)}: ${size(analysis.sizeBytes)}"
        lines += "${getString(R.string.analyze_sdk)}: " + getString(
            R.string.analyze_sdk_value,
            analysis.minSdk.takeIf { it > 0 }?.toString() ?: unknown,
            analysis.targetSdk.takeIf { it > 0 }?.toString() ?: unknown,
        )
        lines += getString(R.string.analyze_splits, analysis.parts.size) + ":"
        analysis.parts.forEach { (name, bytes) -> lines += "  $name · ${size(bytes)}" }
        lines += "${getString(R.string.analyze_signer)}: ${analysis.signer ?: unknown}"
        lines += "${getString(R.string.analyze_cert)}: ${analysis.certSha256 ?: unknown}"
        lines += "${getString(R.string.analyze_abis)}: " +
            analysis.abis.ifEmpty { listOf(getString(R.string.analyze_none)) }.joinToString()
        lines += "${getString(R.string.analyze_features)}: " +
            analysis.features.ifEmpty { listOf(getString(R.string.analyze_none)) }.joinToString()
        if (analysis.componentCounts.size == 4) {
            lines += getString(
                R.string.analyze_components,
                analysis.componentCounts[0], analysis.componentCounts[1],
                analysis.componentCounts[2], analysis.componentCounts[3],
            )
        }
        lines += getString(
            R.string.analyze_risk,
            analysis.permissions.count { it.dangerous }, analysis.permissions.size,
        )
        binding.textDetails.text = lines.joinToString("\n")

        binding.textPermissionsTitle.text = getString(R.string.analyze_permissions, analysis.permissions.size)
        if (analysis.permissions.isEmpty()) {
            binding.textPermissions.text = getString(R.string.analyze_none)
            return
        }
        // Dangerous permissions are coloured and named as such, not just listed among the rest.
        val errorColor = TypedValue().also {
            context.theme.resolveAttribute(AppCompatR.attr.colorError, it, true)
        }.data
        val text = SpannableStringBuilder()
        analysis.permissions.forEachIndexed { index, permission ->
            if (index > 0) text.append("\n")
            val start = text.length
            text.append(permission.name.substringAfterLast('.'))
            if (permission.dangerous) {
                text.append(" (${getString(R.string.analyze_dangerous)})")
                text.setSpan(ForegroundColorSpan(errorColor), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        binding.textPermissions.text = text
    }

    companion object {
        const val TAG = "analyze"
        private const val ARG_PACKAGE = "package"
        private const val ARG_PATH = "path"
        private const val ARG_NAME = "name"

        fun showInstalled(fragments: FragmentManager, packageName: String) {
            if (fragments.findFragmentByTag(TAG) == null) {
                AnalyzeSheet().apply { arguments = bundleOf(ARG_PACKAGE to packageName) }
                    .show(fragments, TAG)
            }
        }

        fun showFile(fragments: FragmentManager, path: String, name: String) {
            if (fragments.findFragmentByTag(TAG) == null) {
                AnalyzeSheet().apply { arguments = bundleOf(ARG_PATH to path, ARG_NAME to name) }
                    .show(fragments, TAG)
            }
        }
    }
}
