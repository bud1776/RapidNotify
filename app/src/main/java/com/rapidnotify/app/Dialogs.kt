package com.rapidnotify.app

import android.content.Context
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object Dialogs {
    private var failures = 0
    private var lockedOutUntil = 0L

    private fun pinField(ctx: Context, hint: String): Pair<FrameLayout, EditText> {
        val et = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            this.hint = hint
            maxLines = 1
        }
        val pad = (20 * ctx.resources.displayMetrics.density).toInt()
        val box = FrameLayout(ctx).apply { setPadding(pad, pad / 2, pad, 0); addView(et) }
        return box to et
    }

    private fun AlertDialog.showWithKeyboard(et: EditText) {
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        show()
        et.requestFocus()
    }

    /** Asks for the current PIN; calls [onOk] if correct (or if no PIN is set). */
    fun askPin(ctx: Context, title: String = "Enter PIN", onOk: () -> Unit) {
        // Already unlocked this session (or no PIN set): go straight through.
        if (!PinLock.isLocked(ctx)) { onOk(); return }
        val now = System.currentTimeMillis()
        if (now < lockedOutUntil) {
            Toast.makeText(ctx, "Too many attempts. Try again in ${(lockedOutUntil - now) / 1000 + 1}s", Toast.LENGTH_SHORT).show()
            return
        }
        val (box, et) = pinField(ctx, "PIN")
        val d = MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Unlock") { _, _ ->
                if (Prefs.checkPin(ctx, et.text.toString())) {
                    failures = 0
                    PinLock.unlocked = true
                    onOk()
                } else {
                    failures++
                    if (failures >= 5) {
                        lockedOutUntil = System.currentTimeMillis() + 30_000
                        failures = 0
                    }
                    Toast.makeText(ctx, "Wrong PIN", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        d.showWithKeyboard(et)
    }

    /** Lets the user choose a new PIN (entered twice). */
    fun setNewPin(ctx: Context, onDone: () -> Unit) {
        val (box, et) = pinField(ctx, "New PIN (4+ digits)")
        val d = MaterialAlertDialogBuilder(ctx)
            .setTitle("Set PIN")
            .setView(box)
            .setPositiveButton("Next") { _, _ ->
                val pin = et.text.toString()
                if (pin.length < 4) {
                    Toast.makeText(ctx, "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val (box2, et2) = pinField(ctx, "Repeat PIN")
                MaterialAlertDialogBuilder(ctx)
                    .setTitle("Confirm PIN")
                    .setView(box2)
                    .setPositiveButton("Save") { _, _ ->
                        if (et2.text.toString() == pin) {
                            Prefs.setPin(ctx, pin)
                            PinLock.unlocked = true
                            Toast.makeText(ctx, "PIN set", Toast.LENGTH_SHORT).show()
                            onDone()
                        } else {
                            Toast.makeText(ctx, "PINs didn't match", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .create()
                    .showWithKeyboard(et2)
            }
            .setNegativeButton("Cancel", null)
            .create()
        d.showWithKeyboard(et)
    }

    fun snooze(ctx: Context, onChanged: () -> Unit) {
        val labels = arrayOf("15 minutes", "1 hour", "4 hours", "8 hours", "Until I turn it back on")
        val mins = longArrayOf(15, 60, 240, 480, -1)
        val b = MaterialAlertDialogBuilder(ctx)
            .setTitle("Silence notifications")
            .setItems(labels) { _, which ->
                val until = if (mins[which] < 0) Long.MAX_VALUE
                else System.currentTimeMillis() + mins[which] * 60_000
                Prefs.setSnoozeUntil(ctx, until)
                onChanged()
            }
        if (Prefs.isSnoozed(ctx)) {
            b.setPositiveButton("Turn sound back on") { _, _ ->
                Prefs.setSnoozeUntil(ctx, 0); onChanged()
            }
        }
        b.setNegativeButton("Cancel", null).show()
    }
}
