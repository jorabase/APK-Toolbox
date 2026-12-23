package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * The user's own picture for a clone's icon, kept by clone package name so every rebuild and
 * update of that clone uses it again, wherever the clone is made from.
 */
object CustomIcons {

    private fun file(context: Context, clonePackage: String): File {
        val safe = clonePackage.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(File(context.filesDir, "custom-icons"), "$safe.png")
    }

    fun load(context: Context, clonePackage: String): Bitmap? {
        val file = file(context, clonePackage)
        if (!file.isFile) return null
        return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
    }

    fun save(context: Context, clonePackage: String, picture: Bitmap) {
        val file = file(context, clonePackage)
        file.parentFile?.mkdirs()
        runCatching {
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    fun delete(context: Context, clonePackage: String) {
        file(context, clonePackage).delete()
    }
}
