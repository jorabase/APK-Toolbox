package io.github.bl3xand.apkcloner.ui.clone

import android.content.Context
import android.view.LayoutInflater
import androidx.core.widget.doAfterTextChanged
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.ClonePackages
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.databinding.DialogAnotherCloneBinding
import io.github.bl3xand.apkcloner.sources.core.Tr
import io.github.bl3xand.apkcloner.ui.showSheet

/**
 * The form for making one more clone of [originalPackage]: the name and the package it will
 * have, prefilled with the next free number ("Name 2", `<original>.clone2`) but both
 * editable, and the mark its icon carries, a number badge until another is picked. [taken]
 * holds the packages already spoken for besides the installed ones, which are read again
 * when the form is sent. A package that cannot be used is said on its field and the sheet
 * stays open; [onMake] gets the chosen name, package and style only once all is well. An
 * empty name falls back to the prefilled one.
 */
fun Context.showAnotherCloneForm(
    originalPackage: String,
    baseLabel: String,
    taken: Set<String>,
    onMake: (name: String, target: String, style: BadgeStyle) -> Unit,
) {
    val installed = runCatching {
        packageManager.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
    }.getOrDefault(emptySet())
    val (nextTarget, number) = ClonePackages.nextFree(originalPackage, taken + installed)
    val defaultName = ClonePackages.label(baseLabel, number)
    val form = DialogAnotherCloneBinding.inflate(LayoutInflater.from(this))
    form.editName.setText(defaultName)
    form.editPackage.setText(nextTarget)
    form.groupBadgeStyle.check(form.chipStyleNumber.id)
    form.editPackage.doAfterTextChanged { form.layoutPackage.error = null }
    showSheet(
        getString(R.string.clone_another),
        getString(R.string.clone_another_form_message),
        content = form.root,
        positive = Tr.get("continue"),
        negative = Tr.get("cancel"),
    ) {
        val target = form.editPackage.text?.toString().orEmpty().trim()
        // Read again now: what was installed when the form opened may have changed since.
        val installedNow = runCatching {
            packageManager.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
        }.getOrDefault(emptySet())
        val error = when {
            !CloneRequest.PACKAGE_NAME.matches(target) -> getString(R.string.error_invalid_package)
            target == originalPackage -> getString(R.string.clone_another_package_original)
            target in taken || target in installedNow ->
                getString(R.string.clone_another_package_taken, target)
            else -> null
        }
        form.layoutPackage.error = error
        if (error != null) {
            form.editPackage.requestFocus()
            return@showSheet false
        }
        val name = form.editName.text?.toString().orEmpty().trim().ifEmpty { defaultName }
        val style = when (form.groupBadgeStyle.checkedChipId) {
            form.chipStyleDot.id -> BadgeStyle.DOT
            form.chipStyleRing.id -> BadgeStyle.RING
            form.chipStyleLetter.id -> BadgeStyle.LETTER
            form.chipStyleNone.id -> BadgeStyle.NONE
            else -> BadgeStyle.NUMBER
        }
        onMake(name, target, style)
        true
    }
}
