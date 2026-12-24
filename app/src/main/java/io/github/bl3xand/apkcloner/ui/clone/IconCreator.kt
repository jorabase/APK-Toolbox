package io.github.bl3xand.apkcloner.ui.clone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.data.IconDesign
import io.github.bl3xand.apkcloner.data.IconShape
import io.github.bl3xand.apkcloner.data.renderIconDesign
import io.github.bl3xand.apkcloner.ui.column
import io.github.bl3xand.apkcloner.ui.dp
import io.github.bl3xand.apkcloner.ui.label
import io.github.bl3xand.apkcloner.ui.showSheet

/**
 * The icon creator: design a clone icon in the app - colours, shape, a letter, number or
 * emoji - with a live preview. [onApply] gets the design and its rendered bitmap; the
 * caller saves both the way it saves a picked photo.
 */
fun Context.showIconCreator(
    initial: IconDesign,
    onApply: (IconDesign, Bitmap) -> Unit,
) {
    var design = initial
    val side = dp(24)

    val preview = ImageView(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(112), dp(112)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
            bottomMargin = dp(8)
        }
    }
    fun refresh() {
        preview.setImageBitmap(renderIconDesign(design, 256))
    }

    fun sectionLabel(textRes: Int) = label(
        getString(textRes), MaterialR.attr.textAppearanceTitleSmall,
    ).apply { setPadding(side, dp(14), side, dp(6)) }

    fun swatches(colors: List<Int>, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(side, 0, side, 0)
        }
        colors.forEach { color ->
            val swatch = android.view.View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(dp(1), 0x33000000)
                }
                contentDescription = getString(R.string.icon_create_colour)
                setOnClickListener { onPick(color); refresh() }
            }
            row.addView(
                swatch,
                LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) },
            )
        }
        return row
    }

    val textInput = EditText(this).apply {
        setText(design.text)
        hint = getString(R.string.icon_create_text_hint)
        filters = arrayOf(InputFilter.LengthFilter(4))
        setSingleLine()
        gravity = Gravity.CENTER
        textSize = 20f
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = side; marginEnd = side }
        doAfterTextChanged {
            design = design.copy(text = it?.toString().orEmpty().take(4))
            refresh()
        }
    }

    val shapeRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(side, 0, side, 0)
    }
    val shapes = listOf(
        IconShape.CIRCLE to R.string.icon_create_shape_circle,
        IconShape.SQUIRCLE to R.string.icon_create_shape_squircle,
        IconShape.ROUNDED to R.string.icon_create_shape_rounded,
    )
    shapes.forEach { (shape, textRes) ->
        val button = MaterialButton(this).apply {
            text = getString(textRes)
            setOnClickListener { design = design.copy(shape = shape); refresh() }
        }
        shapeRow.addView(
            button,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            },
        )
    }

    fun switchRow(textRes: Int, checked: Boolean, onChange: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = getString(textRes)
            isChecked = checked
            setPadding(side, dp(8), side, 0)
            setOnCheckedChangeListener { _, on -> onChange(on); refresh() }
        }

    val sizeSeek = SeekBar(this).apply {
        max = 70
        progress = ((design.textScale - 0.2f) * 100).toInt().coerceIn(0, 70)
        setPadding(side, 0, side, 0)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                design = design.copy(textScale = 0.2f + progress / 100f)
                refresh()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    val content = column().apply {
        addView(preview)
        addView(textInput)
        addView(sectionLabel(R.string.icon_create_background))
        addView(swatches(IconDesign.backgroundColors) { design = design.copy(backgroundColor = it) })
        addView(switchRow(R.string.icon_create_gradient, design.gradient) {
            design = design.copy(gradient = it)
        })
        addView(sectionLabel(R.string.icon_create_shape))
        addView(shapeRow)
        addView(sectionLabel(R.string.icon_create_text_colour))
        addView(swatches(IconDesign.textColors) { design = design.copy(textColor = it) })
        addView(sectionLabel(R.string.icon_create_size))
        addView(sizeSeek)
        addView(switchRow(R.string.icon_create_border, design.border) {
            design = design.copy(border = it)
        })
    }
    refresh()
    showSheet(
        getString(R.string.icon_create),
        content = content,
        positive = getString(R.string.icon_create_apply),
        negative = getString(android.R.string.cancel),
    ) {
        val finalDesign = design.copy(text = design.text.ifEmpty { "A" })
        onApply(finalDesign, renderIconDesign(finalDesign, 512))
        true
    }
}
