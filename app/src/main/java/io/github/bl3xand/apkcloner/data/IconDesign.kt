package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File
import org.json.JSONObject

/** Shape of a user-designed clone icon. */
enum class IconShape { CIRCLE, SQUIRCLE, ROUNDED }

/**
 * A clone icon the user designed in the app: colours, shape and a short text or emoji.
 * Kept by clone package name like [CustomIcons]; the rendered bitmap is also saved through
 * [CustomIcons], so every rebuild and update reuses it exactly like a picked photo.
 */
data class IconDesign(
    val text: String = "A",
    val backgroundColor: Int = 0xFF00897B.toInt(),
    val gradient: Boolean = true,
    val shape: IconShape = IconShape.SQUIRCLE,
    val textColor: Int = Color.WHITE,
    /** Text size as a fraction of the icon, 0.2..0.9. */
    val textScale: Float = 0.55f,
    val border: Boolean = false,
) {
    fun toJson(): String = JSONObject().apply {
        put("text", text)
        put("backgroundColor", backgroundColor)
        put("gradient", gradient)
        put("shape", shape.name)
        put("textColor", textColor)
        put("textScale", textScale.toDouble())
        put("border", border)
    }.toString()

    companion object {
        fun fromJson(raw: String?): IconDesign? = runCatching {
            val json = JSONObject(raw ?: return null)
            IconDesign(
                text = json.optString("text", "A").take(4).ifEmpty { "A" },
                backgroundColor = json.optInt("backgroundColor", 0xFF00897B.toInt()),
                gradient = json.optBoolean("gradient", true),
                shape = runCatching { IconShape.valueOf(json.optString("shape")) }
                    .getOrDefault(IconShape.SQUIRCLE),
                textColor = json.optInt("textColor", Color.WHITE),
                textScale = json.optDouble("textScale", 0.55).toFloat().coerceIn(0.2f, 0.9f),
                border = json.optBoolean("border", false),
            )
        }.getOrNull()

        /** Background and text colours offered in the creator. */
        val backgroundColors = listOf(
            0xFF00897B.toInt(), 0xFF1E88E5.toInt(), 0xFF5E35B1.toInt(), 0xFFD81B60.toInt(),
            0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
            0xFF3949AB.toInt(), 0xFF00838F.toInt(), 0xFF6D4C41.toInt(), 0xFF263238.toInt(),
        )
        val textColors = listOf(
            Color.WHITE, Color.BLACK, 0xFFFFEB3B.toInt(), 0xFFFF9800.toInt(),
            0xFF4FC3F7.toInt(), 0xFFA5D6A7.toInt(), 0xFFF48FB1.toInt(),
        )
    }
}

/** Draws [design] as a square bitmap; emoji in the text render in colour where supported. */
fun renderIconDesign(design: IconDesign, sizePx: Int = 512): Bitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val size = sizePx.toFloat()
    val inset = size * 0.04f
    val rect = RectF(inset, inset, size - inset, size - inset)
    val path = Path()
    when (design.shape) {
        IconShape.CIRCLE -> path.addOval(rect, Path.Direction.CW)
        IconShape.SQUIRCLE -> path.addRoundRect(rect, size * 0.30f, size * 0.30f, Path.Direction.CW)
        IconShape.ROUNDED -> path.addRoundRect(rect, size * 0.16f, size * 0.16f, Path.Direction.CW)
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    if (design.gradient) {
        fill.shader = LinearGradient(
            0f, 0f, size, size,
            lighten(design.backgroundColor), darken(design.backgroundColor),
            Shader.TileMode.CLAMP,
        )
    } else {
        fill.color = design.backgroundColor
    }
    canvas.drawPath(path, fill)
    if (design.border) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.035f
            color = design.textColor
        }
        canvas.drawPath(path, stroke)
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = design.textColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = size * design.textScale.coerceIn(0.2f, 0.9f)
    }
    // Shrink long text so it stays inside the shape.
    val text = design.text.ifEmpty { "A" }
    val maxWidth = size * 0.78f
    val measured = textPaint.measureText(text)
    if (measured > maxWidth && measured > 0f) {
        textPaint.textSize = textPaint.textSize * maxWidth / measured
    }
    val metrics = textPaint.fontMetrics
    val baseline = size / 2f - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(text, size / 2f, baseline, textPaint)
    return bitmap
}

private fun lighten(color: Int): Int = shift(color, 0.25f)
private fun darken(color: Int): Int = shift(color, -0.25f)

private fun shift(color: Int, amount: Float): Int {
    fun channel(value: Int): Int {
        val shifted = if (amount >= 0f) value + (255 - value) * amount else value * (1f + amount)
        return shifted.toInt().coerceIn(0, 255)
    }
    return Color.argb(
        Color.alpha(color),
        channel(Color.red(color)),
        channel(Color.green(color)),
        channel(Color.blue(color)),
    )
}

/** The saved design behind a clone's designed icon, so it can be edited again. */
object IconDesigns {

    private fun file(filesDir: File, clonePackage: String): File =
        File(File(filesDir, "icon-designs"), "${CustomIcons.safeName(clonePackage)}.json")

    private fun file(context: Context, clonePackage: String): File =
        file(context.filesDir, clonePackage)

    fun load(context: Context, clonePackage: String): IconDesign? {
        val file = file(context, clonePackage)
        if (!file.isFile) return null
        return IconDesign.fromJson(runCatching { file.readText() }.getOrNull())
    }

    fun save(context: Context, clonePackage: String, design: IconDesign) =
        saveToDir(context.filesDir, clonePackage, design)

    fun saveToDir(filesDir: File, clonePackage: String, design: IconDesign) {
        val target = file(filesDir, clonePackage)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.writeText(design.toJson())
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
