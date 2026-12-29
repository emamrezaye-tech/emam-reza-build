package ir.emamreza.records.security

import android.content.Context
import android.util.Base64

/**
 * Local app gate. Stores only a salted PBKDF2 verifier; never stores the password.
 * This is an access gate, not a substitute for encrypting the Room database.
 */
object AppLockManager {
    private const val PREFS = "app_lock_v1"
    private const val SALT = "password_salt"
    private const val HASH = "password_hash"
    private const val FAILED_ATTEMPTS = "failed_attempts"
    private const val LOCK_UNTIL = "lock_until"
    private const val BIOMETRIC_ENABLED = "biometric_unlock_enabled"
    private const val LOCK_THRESHOLD = 5
    private const val BASE_LOCK_MS = 30_000L
    private const val MAX_LOCK_MS = 15 * 60_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isBiometricEnabled(context: Context): Boolean = prefs(context).getBoolean(BIOMETRIC_ENABLED, false)

    fun setBiometricEnabled(context: Context, enabled: Boolean): Boolean =
        prefs(context).edit().putBoolean(BIOMETRIC_ENABLED, enabled).commit()

    fun isConfigured(context: Context): Boolean =
        prefs(context).contains(SALT) && prefs(context).contains(HASH)

    fun setPassword(context: Context, password: CharArray): Boolean {
        return try {
            if (!PasswordSecurity.validate(String(password)).valid) return false
            val verifier = PasswordSecurity.createVerifier(password)
            prefs(context).edit()
                .putString(SALT, Base64.encodeToString(verifier.salt, Base64.NO_WRAP))
                .putString(HASH, Base64.encodeToString(verifier.hash, Base64.NO_WRAP))
                .commit()
        } finally {
            password.fill('\u0000')
        }
    }

    internal fun lockoutDelayMs(attempts: Int): Long {
        if (attempts < LOCK_THRESHOLD) return 0L
        val exponent = (attempts - LOCK_THRESHOLD).coerceIn(0, 5)
        return (BASE_LOCK_MS * (1L shl exponent)).coerceAtMost(MAX_LOCK_MS)
    }

    /** Remaining delay after repeated failed unlock attempts. */
    fun lockoutRemainingMs(context: Context, now: Long = System.currentTimeMillis()): Long =
        (prefs(context).getLong(LOCK_UNTIL, 0L) - now).coerceAtLeast(0L)

    fun verifyPassword(context: Context, password: CharArray): Boolean {
        if (lockoutRemainingMs(context) > 0L) {
            password.fill('\u0000')
            return false
        }
        val verified = try {
            val p = prefs(context)
            val saltText = p.getString(SALT, null) ?: return false
            val hashText = p.getString(HASH, null) ?: return false
            val verifier = PasswordSecurity.PasswordVerifier(
                Base64.decode(saltText, Base64.NO_WRAP),
                Base64.decode(hashText, Base64.NO_WRAP)
            )
            PasswordSecurity.verify(password, verifier)
        } catch (_: Exception) {
            false
        } finally {
            password.fill('\u0000')
        }

        val p = prefs(context)
        if (verified) {
            // Fail closed if the successful reset cannot be persisted.
            return p.edit().remove(FAILED_ATTEMPTS).remove(LOCK_UNTIL).commit()
        } else {
            val attempts = (p.getInt(FAILED_ATTEMPTS, 0) + 1).coerceAtMost(10)
            val editor = p.edit().putInt(FAILED_ATTEMPTS, attempts)
            if (attempts >= LOCK_THRESHOLD) {
                editor.putLong(LOCK_UNTIL, System.currentTimeMillis() + lockoutDelayMs(attempts))
            }
            check(editor.commit()) { "ثبت وضعیت امنیتی ورود ناموفق بود." }
            return false
        }
    }

    fun changePassword(context: Context, current: CharArray, next: CharArray): Boolean {
        if (!verifyPassword(context, current)) {
            next.fill('\u0000')
            return false
        }
        return setPassword(context, next)
    }
}
