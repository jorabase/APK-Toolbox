package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File

/**
 * The user's own picture for a clone's icon, kept by clone package name so every rebuild and
 * update of that clone uses it again, wherever the clone is made from.
 */
object CustomIcons {

    private const val MAX_ICON_PX = 1024
    private const val PREVIEW_PX = 128

    internal fun safeName(clonePackage: String): String =
        clonePackage.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun file(filesDir: File, clonePackage: String): File =
        File(File(filesDir, "custom-icons"), "${safeName(clonePackage)}.png")

    private fun file(context: Context, clonePackage: String): File =
        file(context.filesDir, clonePackage)

    fun load(context: Context, clonePackage: String): Bitmap? =
        loadScaled(file(context, clonePackage), MAX_ICON_PX)

    /** Lightweight thumbnail suitable for button icons without holding a full 1024px bitmap. */
    fun loadPreview(context: Context, clonePackage: String): Bitmap? =
        loadScaled(file(context, clonePackage), PREVIEW_PX)

    /**
     * Decodes [uri] with bounds-first subsampling and downscales it so its longest edge is at
     * most [maxSide] pixels (never 0 on extreme aspect ratios). Safe to call off the main thread.
     */
    fun decodeFromUri(context: Context, uri: Uri, maxSide: Int = MAX_ICON_PX): Bitmap? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val scaled = downscale(decoded, maxSide)
        if (scaled !== decoded && !decoded.isRecycled) decoded.recycle()
        scaled
    }.getOrNull()

    /** Downscales [bitmap] so neither dimension exceeds [maxSide], always keeping >= 1px. */
    fun downscale(bitmap: Bitmap, maxSide: Int = MAX_ICON_PX): Bitmap {
        val side = maxOf(bitmap.width, bitmap.height)
        if (side <= maxSide || side <= 0) return bitmap
        val scale = maxSide.toFloat() / side
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    internal fun sampleSizeFor(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        val largest = maxOf(width, height)
        while (largest / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    private fun loadScaled(file: File, maxSide: Int): Bitmap? {
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSide)
            }
            val decoded = BitmapFactory.decodeFile(file.path, options) ?: return null
            val scaled = downscale(decoded, maxSide)
            if (scaled !== decoded && !decoded.isRecycled) decoded.recycle()
            scaled
        }.getOrNull()
    }

    fun save(context: Context, clonePackage: String, picture: Bitmap) =
        saveToDir(context.filesDir, clonePackage, picture)

    fun saveToDir(filesDir: File, clonePackage: String, picture: Bitmap) {
        val target = file(filesDir, clonePackage)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure { temp.delete() }
    }

    fun saveBytes(context: Context, clonePackage: String, bytes: ByteArray) {
        val target = file(context, clonePackage)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.writeBytes(bytes)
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
