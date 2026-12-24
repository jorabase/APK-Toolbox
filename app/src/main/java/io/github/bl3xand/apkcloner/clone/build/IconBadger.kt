package io.github.bl3xand.apkcloner.clone.build

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import io.github.bl3xand.apkcloner.clone.BadgeGlyphs
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import android.util.DisplayMetrics
import android.util.TypedValue
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.chunk.xml.ResXmlElement
import com.reandroid.arsc.value.ValueType
import java.io.ByteArrayOutputStream
import org.xmlpull.v1.XmlPullParser

/**
 * Gives a clone a launcher icon that can be told apart from the original's: the same picture
 * with a coloured mark on it - a dot, a ring, or a ring with a number/letter badge.
 *
 * Nothing is added to the app's resources. The file that defines the icon is swapped for an
 * equivalent one that stacks the dot on top of the app's own layers, so the size of the app and
 * of its resource table does not matter.
 */
class IconBadger(private val context: Context) {

    /**
     * Files of the base APK to replace, by path inside it, to mark the icon of [app]. Empty when
     * the icon is built in a way this cannot safely rewrite. [seed] picks the colour of the dot.
     */
    fun replacements(
        app: ApplicationInfo,
        seed: String,
        style: BadgeStyle = BadgeStyle.DOT,
        label: String? = BadgeStyle.labelFor(seed, style),
    ): Map<String, ByteArray> {
        if (style == BadgeStyle.NONE) return emptyMap()
        val packageManager = context.packageManager
        val resources = packageManager.getResourcesForApplication(app)
        val color = Color.HSVToColor(floatArrayOf(((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat(), 0.75f, 0.9f))

        // Activities may carry an icon of their own, which the launcher prefers.
        val activityIcons = app.sourceDir?.let { sourceDir ->
            runCatching {
                packageManager.getPackageArchiveInfo(sourceDir, PackageManager.GET_ACTIVITIES)
                    ?.activities?.map { it.icon }
            }.getOrNull()
        }.orEmpty()

        val result = HashMap<String, ByteArray>()
        for (icon in (listOf(app.icon) + activityIcons).filter { it != 0 }.distinct()) {
            // A launcher asks for the icon at a density of its own choosing, usually a higher
            // one than the screen's, and so may be handed a different file than the settings
            // are. Every file the icon can resolve to is replaced.
            for (density in DENSITIES) {
                runCatching {
                    val value = TypedValue()
                    if (density == 0) resources.getValue(icon, value, true) else resources.getValueForDensity(icon, density, value, true)
                    val path = value.string?.toString() ?: return@runCatching
                    if (path in result) return@runCatching
                    val replacement = if (path.endsWith(".xml")) adaptiveIcon(resources, icon, color, style, label) else bitmapIcon(resources, icon, density, color, style, label)
                    if (replacement != null) result[path] = replacement
                }
            }
        }
        return result
    }

    /**
     * Files of the base APK to replace so the clone's launcher icon is the user's own
     * [picture] instead of the original's. A plain bitmap icon file is swapped for the
     * picture itself. An adaptive icon keeps its layers, but the foreground layer's bitmap
     * files become the picture (full-bleed, so the launcher mask crops it like any adaptive
     * icon) and the background layer's bitmap files become transparent; the themed
     * (monochrome) layer is dropped so it cannot bring the original picture back. Empty when
     * the icon is built in a way this cannot safely rewrite, e.g. a vector foreground.
     */
    fun customReplacements(app: ApplicationInfo, picture: Bitmap): Map<String, ByteArray> {
        if (picture.isRecycled || picture.width <= 0 || picture.height <= 0) return emptyMap()
        val packageManager = context.packageManager
        val resources = packageManager.getResourcesForApplication(app)
        val square = centerCropSquare(picture)
        val croppedCopy = square !== picture
        try {
            val activityIcons = app.sourceDir?.let { sourceDir ->
                runCatching {
                    packageManager.getPackageArchiveInfo(sourceDir, PackageManager.GET_ACTIVITIES)
                        ?.activities?.map { it.icon }
                }.getOrNull()
            }.orEmpty()

            val result = HashMap<String, ByteArray>()
            var adaptiveFailed = false
            for (icon in (listOf(app.icon) + activityIcons).filter { it != 0 }.distinct()) {
                for (density in DENSITIES) {
                    runCatching {
                        val path = resourcePath(resources, icon, density) ?: return@runCatching
                        if (path in result) return@runCatching
                        if (path.endsWith(".xml")) {
                            if (!adaptiveCustom(resources, icon, square, result)) adaptiveFailed = true
                        } else {
                            result[path] = png(square, legacySize(density))
                        }
                    }
                }
            }
            // The launcher shows the adaptive icon when there is one. If that one could not take
            // the picture (a vector foreground), replacing only the legacy bitmaps would leave
            // the clone looking unchanged - report failure instead, so the caller can mark the
            // icon another way and tell the user.
            return if (adaptiveFailed) emptyMap() else result
        } finally {
            if (croppedCopy && !square.isRecycled) square.recycle()
        }
    }

    /**
     * Whether [app]'s icon can take the user's own picture at all, checked before one is
     * picked: false for an adaptive icon whose foreground is a vector (nothing to swap the
     * picture into), true for bitmap foregrounds and plain bitmap icons.
     */
    fun canUseCustomIcon(app: ApplicationInfo): Boolean {
        val packageManager = context.packageManager
        val resources = runCatching { packageManager.getResourcesForApplication(app) }.getOrNull() ?: return false
        val activityIcons = app.sourceDir?.let { sourceDir ->
            runCatching {
                packageManager.getPackageArchiveInfo(sourceDir, PackageManager.GET_ACTIVITIES)
                    ?.activities?.map { it.icon }
            }.getOrNull()
        }.orEmpty()
        var sawIcon = false
        for (icon in (listOf(app.icon) + activityIcons).filter { it != 0 }.distinct()) {
            var checkedAdaptive = false
            for (density in DENSITIES) {
                val path = resourcePath(resources, icon, density) ?: continue
                sawIcon = true
                if (!path.endsWith(".xml") || checkedAdaptive) continue
                checkedAdaptive = true
                // Match adaptiveCustom(): both background and a bitmap foreground are required.
                val layers = adaptiveLayers(resources, icon) ?: return false
                layers["background"]?.takeIf { it != 0 } ?: return false
                val foreground = layers["foreground"]?.takeIf { it != 0 } ?: return false
                val foregroundIsBitmap = DENSITIES.any { d ->
                    resourcePath(resources, foreground, d)?.endsWith(".xml") == false
                }
                if (!foregroundIsBitmap) return false
            }
        }
        return sawIcon
    }

    /** The drawable each layer of an `<adaptive-icon>` names, or null if it is not one. */
    private fun adaptiveLayers(resources: Resources, icon: Int): Map<String, Int>? {
        val layers = HashMap<String, Int>()
        val plain = runCatching {
            resources.getXml(icon).use { parser ->
                var depth = 0
                while (true) {
                    when (parser.next()) {
                        XmlPullParser.END_DOCUMENT -> break
                        XmlPullParser.END_TAG -> depth--
                        XmlPullParser.START_TAG -> {
                            depth++
                            if (depth == 1 && parser.name != "adaptive-icon") return@use false
                            if (depth == 2) layers[parser.name] = parser.getAttributeResourceValue(ANDROID_NS, "drawable", 0)
                        }
                    }
                }
                true
            }
        }.getOrDefault(false)
        return layers.takeIf { plain }
    }

    /** Rewrites one adaptive icon in [result]; see [customReplacements]. */
    private fun adaptiveCustom(
        resources: Resources,
        icon: Int,
        square: Bitmap,
        result: MutableMap<String, ByteArray>,
    ): Boolean {
        val layers = adaptiveLayers(resources, icon) ?: return false
        val background = layers["background"]?.takeIf { it != 0 } ?: return false
        val foreground = layers["foreground"]?.takeIf { it != 0 } ?: return false

        // The picture goes in the foreground layer's bitmap files. A vector foreground has
        // none, and swapping its XML for a picture would break the icon, so it is left alone.
        var replaced = false
        for (density in DENSITIES) {
            val path = resourcePath(resources, foreground, density) ?: continue
            if (path.endsWith(".xml") || path in result) continue
            result[path] = png(square, adaptiveSize(density))
            replaced = true
        }
        if (!replaced) return false
        // Nothing of the original may show around the picture.
        for (density in DENSITIES) {
            val path = resourcePath(resources, background, density) ?: continue
            if (path.endsWith(".xml") || path in result) continue
            result[path] = png(null, adaptiveSize(density))
        }
        // The same adaptive icon without its monochrome layer.
        for (density in DENSITIES) {
            val path = resourcePath(resources, icon, density) ?: continue
            if (!path.endsWith(".xml") || path in result) continue
            val document = ResXmlDocument()
            val root = document.newElement("adaptive-icon")
            root.newElement("background").reference(background)
            root.newElement("foreground").reference(foreground)
            document.refreshFull()
            result[path] = document.bytes
        }
        return true
    }

    /** The file a resource resolves to at [density] (0 = the screen's own), or null. */
    private fun resourcePath(resources: Resources, id: Int, density: Int): String? = runCatching {
        val value = TypedValue()
        if (density == 0) resources.getValue(id, value, true)
        else resources.getValueForDensity(id, density, value, true)
        value.string?.toString()
    }.getOrNull()

    /** [picture] centre-cropped to a square, so it fills the icon without stretching. */
    private fun centerCropSquare(picture: Bitmap): Bitmap {
        val side = minOf(picture.width, picture.height)
        if (side == picture.width && side == picture.height) return picture
        return Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
    }

    /** [square] as a PNG of [size] pixels; a null picture is a fully transparent square. */
    private fun png(square: Bitmap?, size: Int): ByteArray {
        val bitmap = if (square == null) Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        else Bitmap.createScaledBitmap(square, size, size, true)
        try {
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            if (bitmap !== square && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** Pixel size of an adaptive layer (108dp) at [density]; generous when unknown. */
    private fun adaptiveSize(density: Int): Int =
        if (density == 0) MAX_BITMAP else (108 * density / 160).coerceIn(MIN_BITMAP, MAX_BITMAP)

    /** Pixel size of a plain launcher icon (48dp) at [density], kept crisp for launchers. */
    private fun legacySize(density: Int): Int =
        if (density == 0) MAX_BITMAP else (48 * density / 160).coerceIn(192, MAX_BITMAP)

    /**
     * The app's `<adaptive-icon>` again, with the same background, and a foreground that is the
     * original one plus the mark. Null if the original is not a plain adaptive icon. The mark
     * is stacked over the foreground layer, so a vector foreground is marked exactly like a
     * bitmap one - this is what a photo cannot do.
     */
    private fun adaptiveIcon(
        resources: Resources,
        icon: Int,
        color: Int,
        style: BadgeStyle,
        label: String?,
    ): ByteArray? {
        val layers = adaptiveLayers(resources, icon) ?: return null
        val background = layers["background"]?.takeIf { it != 0 } ?: return null
        val foreground = layers["foreground"]?.takeIf { it != 0 } ?: return null
        return BadgeXml.adaptive(background, foreground, layers["monochrome"]?.takeIf { it != 0 }, color, style, label)
    }

    /** A plain bitmap icon: the same picture, redrawn with the dot on it. */
    private fun bitmapIcon(resources: Resources, icon: Int, density: Int, color: Int, style: BadgeStyle, label: String?): ByteArray? {
        val drawable = if (density == 0) resources.getDrawable(icon, null)
            else resources.getDrawableForDensity(icon, density, null) ?: return null
        val size = drawable.intrinsicWidth.let { if (it <= 0) MAX_BITMAP else it.coerceIn(MIN_BITMAP, MAX_BITMAP) }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // A launcher sizes a plain picture by how much of it is filled, so the dot would come
        // out differently on every app. A frame too faint to see makes every picture count as
        // filled edge to edge: all of them are then shrunk alike, and so are their dots.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = Color.argb(FRAME_ALPHA, 255, 255, 255)
        canvas.drawRect(0.5f, 0.5f, size - 0.5f, size - 0.5f, paint)
        paint.style = Paint.Style.FILL

        if (style == BadgeStyle.RING || style == BadgeStyle.NUMBER || style == BadgeStyle.LETTER) {
            // A thick ring around the picture's edge, white under the colour so it shows on
            // any picture. The picture is shrunk by the launcher (see LEGACY_SCALE), so the
            // ring is drawn at the picture's own edge and lands inside the mask.
            val stroke = size * 0.07f
            paint.style = Paint.Style.STROKE
            paint.color = Color.WHITE
            paint.strokeWidth = stroke + size * 0.03f
            canvas.drawCircle(size / 2f, size / 2f, size / 2f - paint.strokeWidth / 2, paint)
            paint.color = color
            paint.strokeWidth = stroke
            canvas.drawCircle(size / 2f, size / 2f, size / 2f - stroke / 2 - size * 0.015f, paint)
            paint.style = Paint.Style.FILL
        }
        if (style == BadgeStyle.NUMBER || style == BadgeStyle.LETTER) {
            // A big badge in the corner with the clone's number or letter on it.
            val radius = size * 0.17f
            val center = size * 0.74f
            paint.color = Color.WHITE
            canvas.drawCircle(center, center, radius + size * 0.02f, paint)
            paint.color = color
            canvas.drawCircle(center, center, radius, paint)
            if (!label.isNullOrEmpty()) {
                paint.color = Color.WHITE
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = radius * 1.25f
                val metrics = paint.fontMetrics
                canvas.drawText(label, center, center - (metrics.ascent + metrics.descent) / 2, paint)
            }
        } else if (style == BadgeStyle.DOT) {
            val ring = size * RING_SHARE / LEGACY_SCALE
            val radius = size * DOT_SHARE / LEGACY_SCALE / 2
            // As far out as the dot of an adaptive icon, or as far as the picture has room for.
            val center = minOf(size * (0.5f + (DOT_CENTER - 0.5f) / LEGACY_SCALE), size - radius - ring)
            paint.color = Color.WHITE
            canvas.drawCircle(center, center, radius + ring, paint)
            paint.color = color
            canvas.drawCircle(center, center, radius, paint)
        }
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun ResXmlElement.reference(resourceId: Int) {
        getOrCreateAndroidAttribute("drawable", android.R.attr.drawable).apply {
            setValueType(ValueType.REFERENCE)
            setData(resourceId)
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        // An adaptive layer is 108dp, of which the middle 72dp is seen.
        const val LAYER_DP = 108f
        const val VISIBLE_DP = 72f

        // One dot for every kind of icon, given as shares of the part of the icon that is
        // seen: how far across the coloured disc is, how wide the white ring around it, and
        // where the centre is, counted from the top left. The place is the bottom right corner:
        // as far out along the diagonal as a round mask leaves room for the whole dot, so that
        // it covers as little of the picture as it can. A plain picture ends sooner than that
        // once it is shrunk (see LEGACY_SCALE); its dot sits in the corner of the picture.
        const val DOT_SHARE = 0.2f
        const val RING_SHARE = 0.02f
        const val DOT_CENTER = 0.76f

        private const val LAYER_MARGIN = (LAYER_DP - VISIBLE_DP) / 2

        // A plain picture is shown smaller than an adaptive icon: a launcher shrinks one that
        // is filled edge to edge to about this share to fit it inside its mask. The dot is
        // drawn larger and further out by as much, so that on screen it lands where the dot
        // of an adaptive icon does, at the same size.
        const val LEGACY_SCALE = 0.62f

        /** Just above what a launcher still counts as a visible pixel. */
        const val FRAME_ALPHA = 48

        const val MIN_BITMAP = 48
        const val MAX_BITMAP = 512

        /** The screen's own density first, then every bucket a launcher may ask for. */
        val DENSITIES = intArrayOf(
            0, DisplayMetrics.DENSITY_LOW, DisplayMetrics.DENSITY_MEDIUM, DisplayMetrics.DENSITY_HIGH,
            DisplayMetrics.DENSITY_XHIGH, DisplayMetrics.DENSITY_XXHIGH, DisplayMetrics.DENSITY_XXXHIGH,
        )
    }
}

/**
 * Builds the binary XML of an adaptive icon with a mark stacked over its foreground layer.
 * Kept apart from [IconBadger] (no Context, no Resources) so the generated document can be
 * unit-tested: element and attribute ids, value types and dimension/fraction encodings are
 * exactly what aapt2 would emit for the equivalent text XML.
 */
internal object BadgeXml {

    /**
     * `<adaptive-icon>` with the original [background]/[foreground] (and [monochrome] when
     * present), the foreground wrapped in a layer-list with the [style] mark on top.
     */
    fun adaptive(
        background: Int,
        foreground: Int,
        monochrome: Int?,
        color: Int,
        style: BadgeStyle,
        label: String?,
    ): ByteArray {
        val document = ResXmlDocument()
        val root = document.newElement("adaptive-icon")
        root.newElement("background").reference(background)
        val stack = root.newElement("foreground").newElement("layer-list")
        stack.newElement("item").reference(foreground)
        mark(stack, color, style, label)
        // Themed icons are drawn from this layer alone, in one colour: the mark goes here
        // too, or a clone on a themed home screen would look exactly like the original.
        // A glyph cannot be cut out of a one-colour layer, so number/letter keep the ring
        // and badge disc there.
        if (monochrome != null) {
            val themed = root.newElement("monochrome").newElement("layer-list")
            themed.newElement("item").reference(monochrome)
            mark(themed, Color.WHITE, style, label, glyph = false)
        }
        document.refreshFull()
        return document.bytes
    }

    /** Adds the mark's items on top of a layer-list [stack]. */
    private fun mark(stack: ResXmlElement, color: Int, style: BadgeStyle, label: String?, glyph: Boolean = true) {
        when (style) {
            BadgeStyle.NONE -> Unit
            BadgeStyle.DOT -> {
                // A white disc with a coloured one on top.
                stack.newElement("item").disc(DOT_SHARE + 2 * RING_SHARE, Color.WHITE, DOT_CENTER)
                stack.newElement("item").disc(DOT_SHARE, color, DOT_CENTER)
            }
            BadgeStyle.RING -> ring(stack, color)
            BadgeStyle.NUMBER, BadgeStyle.LETTER -> {
                ring(stack, color)
                stack.newElement("item").disc(BADGE_SHARE + 2 * RING_SHARE, Color.WHITE, BADGE_CENTER)
                stack.newElement("item").disc(BADGE_SHARE, color, BADGE_CENTER)
                val path = if (glyph) BadgeGlyphs.pathFor(label) else null
                if (path != null) stack.newElement("item").glyph(path)
            }
        }
    }

    /**
     * A thick ring around the visible icon's edge: an oval shape with a transparent fill and
     * a coloured stroke, white underneath so it shows on any picture. The oval is inset to
     * the visible 72dp of the 108dp layer; the stroke width is a dimension, so it scales
     * with the icon like the layers do.
     */
    private fun ring(stack: ResXmlElement, color: Int) {
        stack.newElement("item").ovalStroke(Color.WHITE, RING_STROKE_DP + 2f)
        stack.newElement("item").ovalStroke(color, RING_STROKE_DP)
    }

    private fun ResXmlElement.ovalStroke(color: Int, strokeDp: Float) {
        // Inset so the stroke's outer edge sits on the visible area's edge.
        val inset = (LAYER_MARGIN + strokeDp / 2) / LAYER_DP
        val shape = insetBox(inset, inset).newElement("shape")
        shape.value("shape", android.R.attr.shape, ValueType.DEC, SHAPE_OVAL)
        shape.newElement("solid").value("color", android.R.attr.color, ValueType.COLOR_ARGB8, Color.TRANSPARENT)
        shape.newElement("stroke").apply {
            value("width", android.R.attr.width, ValueType.DIMENSION, complex(strokeDp, TypedValue.COMPLEX_UNIT_DIP))
            value("color", android.R.attr.color, ValueType.COLOR_ARGB8, color)
        }
    }

    /**
     * A filled circle, [share] of the visible icon across, centred at [center] (a share of
     * the visible icon from the top left). Placed with insets, which are fractions of the
     * layer, so it keeps its place and size at any icon size.
     */
    private fun ResXmlElement.disc(share: Float, color: Int, center: Float) {
        val start = (LAYER_MARGIN + VISIBLE_DP * (center - share / 2)) / LAYER_DP
        val end = 1f - (LAYER_MARGIN + VISIBLE_DP * (center + share / 2)) / LAYER_DP
        val shape = insetBox(start, end).newElement("shape")
        shape.value("shape", android.R.attr.shape, ValueType.DEC, SHAPE_OVAL)
        shape.newElement("solid").value("color", android.R.attr.color, ValueType.COLOR_ARGB8, color)
    }

    /**
     * The badge glyph: a `<vector>` of white stroke paths, inset into the badge disc.
     * A vector drawable is a valid layer-list item child, so the letter/number is drawn by
     * the launcher itself at whatever size it asks for - no font, no bitmap resource.
     */
    private fun ResXmlElement.glyph(pathData: String) {
        val boxShare = GLYPH_SHARE * VISIBLE_DP / LAYER_DP
        val center = (LAYER_MARGIN + VISIBLE_DP * BADGE_CENTER) / LAYER_DP
        val start = center - boxShare / 2
        val end = 1f - (center + boxShare / 2)
        val vector = insetBox(start, end).newElement("vector")
        vector.value("width", android.R.attr.width, ValueType.DIMENSION, complex(24f, TypedValue.COMPLEX_UNIT_DIP))
        vector.value("height", android.R.attr.height, ValueType.DIMENSION, complex(24f, TypedValue.COMPLEX_UNIT_DIP))
        vector.value("viewportWidth", android.R.attr.viewportWidth, ValueType.FLOAT, java.lang.Float.floatToIntBits(100f))
        vector.value("viewportHeight", android.R.attr.viewportHeight, ValueType.FLOAT, java.lang.Float.floatToIntBits(100f))
        vector.newElement("path").apply {
            stringValue("pathData", android.R.attr.pathData, pathData)
            value("strokeColor", android.R.attr.strokeColor, ValueType.COLOR_ARGB8, Color.WHITE)
            value("strokeWidth", android.R.attr.strokeWidth, ValueType.FLOAT, java.lang.Float.floatToIntBits(13f))
            value("fillColor", android.R.attr.fillColor, ValueType.COLOR_ARGB8, Color.TRANSPARENT)
            // 1 = round, for both caps and joins, so segment ends do not spike.
            value("strokeLineCap", android.R.attr.strokeLineCap, ValueType.DEC, 1)
            value("strokeLineJoin", android.R.attr.strokeLineJoin, ValueType.DEC, 1)
        }
    }

    /** This item's `<inset>` wrapper, inset by the given fractions of the layer. */
    private fun ResXmlElement.insetBox(start: Float, end: Float): ResXmlElement =
        newElement("inset").apply {
            fraction("insetLeft", android.R.attr.insetLeft, start)
            fraction("insetTop", android.R.attr.insetTop, start)
            fraction("insetRight", android.R.attr.insetRight, end)
            fraction("insetBottom", android.R.attr.insetBottom, end)
        }

    private fun ResXmlElement.reference(resourceId: Int) =
        value("drawable", android.R.attr.drawable, ValueType.REFERENCE, resourceId)

    private fun ResXmlElement.fraction(name: String, attribute: Int, share: Float) =
        value(name, attribute, ValueType.FRACTION, complex(share, TypedValue.COMPLEX_UNIT_FRACTION))

    private fun ResXmlElement.value(name: String, attribute: Int, type: ValueType, data: Int) {
        getOrCreateAndroidAttribute(name, attribute).apply {
            setValueType(type)
            setData(data)
        }
    }

    private fun ResXmlElement.stringValue(name: String, attribute: Int, text: String) {
        getOrCreateAndroidAttribute(name, attribute).setValueAsString(text)
    }

    /**
     * A dimension or fraction in the fixed-point form compiled resources store them in: a
     * 24-bit mantissa, a radix saying where its binary point is, and the unit.
     */
    internal fun complex(value: Float, unit: Int): Int {
        val bits = (value * (1 shl 23) + 0.5f).toLong()
        val (radix, shift) = when {
            bits and 0x7FFFFFL == 0L -> COMPLEX_RADIX_23P0 to 23
            bits and 0x7FFFFFL.inv() == 0L -> COMPLEX_RADIX_0P23 to 0
            bits and 0x7FFFFFFFL.inv() == 0L -> COMPLEX_RADIX_8P15 to 8
            bits and 0x7FFFFFFFFFL.inv() == 0L -> COMPLEX_RADIX_16P7 to 16
            else -> COMPLEX_RADIX_23P0 to 23
        }
        val mantissa = ((bits shr shift) and 0xFFFFFF).toInt()
        return (mantissa shl 8) or (radix shl 4) or unit
    }

    private const val SHAPE_OVAL = 1
    private const val COMPLEX_RADIX_23P0 = 0
    private const val COMPLEX_RADIX_16P7 = 1
    private const val COMPLEX_RADIX_8P15 = 2
    private const val COMPLEX_RADIX_0P23 = 3

    // An adaptive layer is 108dp, of which the middle 72dp is seen.
    private const val LAYER_DP = 108f
    private const val VISIBLE_DP = 72f
    private const val LAYER_MARGIN = (LAYER_DP - VISIBLE_DP) / 2

    // Shares of the visible icon, as in IconBadger: the dot, its white ring, and where the
    // centre is counted from the top left.
    private const val DOT_SHARE = 0.2f
    private const val RING_SHARE = 0.02f
    private const val DOT_CENTER = 0.76f

    // The number/letter badge is bigger than the dot, so the glyph on it can be read.
    private const val BADGE_SHARE = 0.3f
    private const val BADGE_CENTER = 0.72f
    private const val GLYPH_SHARE = 0.19f

    /** How thick the ring around the icon is, in dp of the 72dp visible area. */
    private const val RING_STROKE_DP = 5f
}
