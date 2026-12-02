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
    const val DEFAULT_SERVER = "https://ntfy.sh"
    const val DEFAULT_EMERGENCY = "URGENT - I need help now!"

    const val KEY_USERNAME = "username"
    const val KEY_EMERGENCY = "emergency_message"
    const val KEY_SERVER = "server"
    const val KEY_TOPIC = "topic"
    const val KEY_TOKEN = "token"
    const val KEY_MASK = "mask"
    const val KEY_PIN = "pin"
    const val KEY_TRACKER = "show_tracker"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_PIN_SALT = "pin_salt"
    private const val KEY_SNOOZE = "snooze_until"
    private const val KEY_ONBOARDED = "onboarded"

    private val TOPIC_RE = Regex("^[-_A-Za-z0-9]{1,64}$")

    fun sp(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    fun server(ctx: Context): String =
        (sp(ctx).getString(KEY_SERVER, null) ?: "").trim().trimEnd('/').ifEmpty { DEFAULT_SERVER }

    fun topic(ctx: Context): String = (sp(ctx).getString(KEY_TOPIC, null) ?: "").trim()
    fun token(ctx: Context): String = (sp(ctx).getString(KEY_TOKEN, null) ?: "").trim()
    fun username(ctx: Context): String = (sp(ctx).getString(KEY_USERNAME, null) ?: "").trim()
    fun emergencyMessage(ctx: Context): String =
        (sp(ctx).getString(KEY_EMERGENCY, null) ?: "").trim().ifEmpty { DEFAULT_EMERGENCY }
    fun mask(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_MASK, false)
    fun showTracker(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_TRACKER, true)

    fun isValidTopic(t: String) = TOPIC_RE.matches(t.trim())
    fun isConfigured(ctx: Context) = isValidTopic(topic(ctx))

    fun withName(ctx: Context, msg: String): String {
        val u = username(ctx)
        return if (u.isEmpty()) msg else "$u: $msg"
    }

    /** Key that identifies the current subscription, so "since" resets when server/topic change. */
    fun subscriptionKey(ctx: Context) = "since_" + sha256(server(ctx) + "|" + topic(ctx)).take(16)
    fun since(ctx: Context): String? = sp(ctx).getString(subscriptionKey(ctx), null)
    fun setSince(ctx: Context, v: String) = sp(ctx).edit { putString(subscriptionKey(ctx), v) }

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

    private fun sha256(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).toHex()

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
