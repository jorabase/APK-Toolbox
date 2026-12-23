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

    private fun file(context: Context, clonePackage: String): File {
        val safe = clonePackage.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(File(context.filesDir, "icon-styles"), "$safe.txt")
    }

    fun load(context: Context, clonePackage: String): BadgeStyle? {
        val file = file(context, clonePackage)
        if (!file.isFile) return null
        return BadgeStyle.of(runCatching { file.readText().trim() }.getOrNull())
    }

    fun save(context: Context, clonePackage: String, style: BadgeStyle) {
        val file = file(context, clonePackage)
        file.parentFile?.mkdirs()
        runCatching { file.writeText(style.name) }
    }

    fun delete(context: Context, clonePackage: String) {
        file(context, clonePackage).delete()
    }
}
