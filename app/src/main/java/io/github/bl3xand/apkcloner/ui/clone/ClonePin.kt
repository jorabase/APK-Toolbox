package io.github.bl3xand.apkcloner.ui.clone

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.data.CloneLock
import io.github.bl3xand.apkcloner.log.AppLog
import io.github.bl3xand.apkcloner.ui.Messages
import io.github.bl3xand.apkcloner.ui.Spacing
import io.github.bl3xand.apkcloner.ui.add
import io.github.bl3xand.apkcloner.ui.column
import io.github.bl3xand.apkcloner.ui.showSheet

/**
 * Asks for PINs in a sheet of the app's own kind: one numeric password field per entry in
 * [hints]. [onEntered] gets what was typed and returns whether the sheet may close, so a
 * wrong or unusable PIN is said and asked again instead of closing the question.
 */
fun Context.askPins(
    title: CharSequence,
    message: CharSequence?,
    hints: List<Int>,
    positive: String,
    onEntered: (List<String>) -> Boolean,
) {
    val edits = ArrayList<TextInputEditText>()
    val content = column(Spacing.SHEET)
    for ((index, hint) in hints.withIndex()) {
        val layout = TextInputLayout(this, null, MaterialR.attr.textInputOutlinedStyle).apply {
            this.hint = getString(hint)
        }
        val edit = TextInputEditText(layout.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine()
            imeOptions = if (index == hints.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
        }
        layout.addView(edit)
        edits += edit
        content.add(layout, topMargin = if (index == 0) 0 else 8)
    }
    showSheet(
        title, message, content,
        positive = positive, negative = getString(android.R.string.cancel),
    ) {
        onEntered(edits.map { it.text?.toString().orEmpty() })
    }
    edits.firstOrNull()?.requestFocus()
}

/**
 * The gate in front of a clone page: [onUnlocked] runs at once when no PIN is set or it was
 * already entered this session; otherwise it runs only after the right PIN. A wrong PIN is
 * denied and the page stays closed.
 */
/**
 * Same PIN sheet as [askPins], but runs [check] on a background thread so PBKDF2 hashing
 * does not block the main thread. [onDone] runs back on the main thread when the dialog is
 * still showing and the host activity is alive; returning true closes the sheet.
 */
fun <R> Context.askPinsAsync(
    title: CharSequence,
    message: CharSequence?,
    hints: List<Int>,
    positive: String,
    check: (List<String>) -> R,
    onDone: (R) -> Boolean,
) {
    val edits = ArrayList<TextInputEditText>()
    val content = column(Spacing.SHEET)
    for ((index, hint) in hints.withIndex()) {
        val layout = TextInputLayout(this, null, MaterialR.attr.textInputOutlinedStyle).apply {
            this.hint = getString(hint)
        }
        val edit = TextInputEditText(layout.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine()
            imeOptions = if (index == hints.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
        }
        layout.addView(edit)
        edits += edit
        content.add(layout, topMargin = if (index == 0) 0 else 8)
    }
    val busy = AtomicBoolean(false)
    val main = Handler(Looper.getMainLooper())
    lateinit var dialog: BottomSheetDialog
    dialog = showSheet(
        title, message, content,
        positive = positive, negative = getString(android.R.string.cancel),
    ) {
        if (!busy.compareAndSet(false, true)) return@showSheet false
        val entered = edits.map { it.text?.toString().orEmpty() }
        thread(name = "clone-pin-check") {
            val result = runCatching { check(entered) }
            main.post {
                busy.set(false)
                val activity = this@askPinsAsync as? Activity
                if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@post
                if (!dialog.isShowing) return@post
                result.onSuccess { value ->
                    if (onDone(value)) dialog.dismiss()
                }.onFailure { error ->
                    AppLog.error("Clone PIN check failed", error)
                    Messages.show(error.message ?: error.javaClass.simpleName)
                }
            }
        }
        false
    }
    edits.firstOrNull()?.requestFocus()
}

fun Context.openClonePage(onUnlocked: () -> Unit) {
    if (CloneLock.isUnlocked(this)) {
        onUnlocked()
        return
    }
    val appContext = applicationContext
    askPinsAsync(
        getString(R.string.clone_lock_title),
        getString(R.string.clone_lock_prompt),
        listOf(R.string.clone_lock_enter),
        getString(android.R.string.ok),
        check = { pins -> CloneLock.verify(appContext, pins.first()) },
        onDone = { ok ->
            if (ok) {
                onUnlocked()
                true
            } else {
                Messages.show(getString(R.string.clone_lock_wrong))
                false
            }
        },
    )
}
