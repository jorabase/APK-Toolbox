package io.github.bl3xand.apkcloner.data

import android.content.Context
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import java.io.File

/**
 * The icon mark style chosen for a clone, kept by clone package name like [CustomIcons] so
 * every rebuild and update of that clone is marked the same way, wherever it is made from.
 * Nothing stored means the old behaviour: a dot when the clone is badged, no mark otherwise.
 */
object IconStyles {

    private fun file(filesDir: File, clonePackage: String): File =
        File(File(filesDir, "icon-styles"), "${CustomIcons.safeName(clonePackage)}.txt")

    private fun file(context: Context, clonePackage: String): File =
        file(context.filesDir, clonePackage)

    fun load(context: Context, clonePackage: String): BadgeStyle? {
        val file = file(context, clonePackage)
        if (!file.isFile) return null
        return BadgeStyle.of(runCatching { file.readText().trim() }.getOrNull())
    }

    fun save(context: Context, clonePackage: String, style: BadgeStyle) =
        saveToDir(context.filesDir, clonePackage, style)

    fun saveToDir(filesDir: File, clonePackage: String, style: BadgeStyle) {
        val target = file(filesDir, clonePackage)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.writeText(style.name)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure { temp.delete() }
    }

    fun delete(context: Context, clonePackage: String) {
        file(context, clonePackage).delete()
    }
}
