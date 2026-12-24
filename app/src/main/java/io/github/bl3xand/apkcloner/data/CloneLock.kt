package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A PIN that gates the clone pages inside this app: with one set, opening a clone's page
 * asks for it once per app session. It does not lock the clone app itself - Android gives
 * no honest way to do that from here (an accessibility app-lock would be invasive and
 * fragile), and the settings text says so.
 *
 * Only a salted PBKDF2 hash is stored, in its own preferences file so the whole-app backup
 * (which exports the "settings" preferences) never carries it. The PIN itself is never
 * stored and never logged.
 */
object CloneLock {

    /** A PIN is 4 to 8 digits: long enough to mean something, short enough to type. */
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 8

    private const val PREFS = "clone_lock"
    private const val KEY_SALT = "salt"
    private const val KEY_HASH = "hash"
    private const val KEY_ITERATIONS = "iterations"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    /** Whether the PIN has been entered since this process started. */
    @Volatile
    private var unlockedThisSession = false

    fun isSet(context: Context): Boolean =
        prefs(context).contains(KEY_HASH) && prefs(context).contains(KEY_SALT)

    /** Whether a clone page may open without asking: no PIN set, or already entered. */
    fun isUnlocked(context: Context): Boolean = !isSet(context) || unlockedThisSession

    fun isValidPin(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it.isDigit() }

    /** Sets or replaces the PIN. The caller has already checked the current one, if any. */
    fun set(context: Context, pin: String) {
        require(isValidPin(pin)) { "PIN must be $MIN_LENGTH-$MAX_LENGTH digits" }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = derive(pin, salt, ITERATIONS)
        prefs(context).edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(KEY_ITERATIONS, ITERATIONS)
            .apply()
        // Whoever just set it has proved they know it; do not ask again this session.
        unlockedThisSession = true
    }

    /** Whether [pin] is the set PIN; a right answer unlocks the rest of the session. */
    fun verify(context: Context, pin: String): Boolean {
        val stored = prefs(context)
        val salt = stored.getString(KEY_SALT, null)?.let {
            runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull()
        } ?: return false
        val expected = stored.getString(KEY_HASH, null)?.let {
            runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull()
        } ?: return false
        val iterations = stored.getInt(KEY_ITERATIONS, ITERATIONS).takeIf { it > 0 } ?: ITERATIONS
        val actual = derive(pin, salt, iterations)
        val right = MessageDigest.isEqual(expected, actual)
        if (right) unlockedThisSession = true
        return right
    }

    /** Removes the PIN. The caller has already checked the current one. */
    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        unlockedThisSession = false
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
