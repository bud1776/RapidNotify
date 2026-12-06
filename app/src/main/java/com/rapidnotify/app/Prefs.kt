package com.rapidnotify.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object Prefs {
    /** Global (not per-group) settings. Group settings live in [Group]. */
    const val KEY_PIN = "pin"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_PIN_SALT = "pin_salt"
    private const val KEY_SNOOZE = "snooze_until"
    private const val KEY_ONBOARDED = "onboarded"

    fun sp(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    // ---- Snooze ----
    fun snoozeUntil(ctx: Context): Long = sp(ctx).getLong(KEY_SNOOZE, 0L)
    fun isSnoozed(ctx: Context) = snoozeUntil(ctx) > System.currentTimeMillis()
    fun setSnoozeUntil(ctx: Context, t: Long) = sp(ctx).edit { putLong(KEY_SNOOZE, t) }

    var Context.onboarded: Boolean
        get() = sp(this).getBoolean(KEY_ONBOARDED, false)
        set(v) = sp(this).edit { putBoolean(KEY_ONBOARDED, v) }

    // ---- PIN ----
    fun hasPin(ctx: Context) = sp(ctx).getString(KEY_PIN_HASH, null) != null

    fun setPin(ctx: Context, pin: String?) {
        sp(ctx).edit {
            if (pin.isNullOrEmpty()) {
                remove(KEY_PIN_HASH); remove(KEY_PIN_SALT)
            } else {
                val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                putString(KEY_PIN_SALT, salt.toHex())
                putString(KEY_PIN_HASH, pbkdf2(pin, salt).toHex())
            }
        }
    }

    fun checkPin(ctx: Context, pin: String): Boolean {
        val hash = sp(ctx).getString(KEY_PIN_HASH, null) ?: return true
        val salt = sp(ctx).getString(KEY_PIN_SALT, null)?.fromHex() ?: return false
        return MessageDigest.isEqual(pbkdf2(pin, salt).toHex().toByteArray(), hash.toByteArray())
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 20000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
