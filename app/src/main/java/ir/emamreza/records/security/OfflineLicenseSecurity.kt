package ir.emamreza.records.security

import android.content.Context
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID

/** Shared offline license verification. Signing code exists only in the admin flavor. */
object OfflineLicenseSecurity {
    private const val PREFS = "emamreza_offline_license"
    private const val INSTALL_ID = "installation_id"
    private const val PUBLIC_KEY = "trusted_admin_public_key"
    private const val LAST_SEQUENCE = "last_sequence"
    private const val LAST_TIME = "last_trusted_time"
    private const val USERNAME = "licensed_username"
    private const val EXPIRES_AT = "license_expires_at"
    private const val CODE_ID = "license_code_id"
    private const val CLOCK_TOLERANCE_MS = 5 * 60 * 1000L

    data class LicensePayload(
        val username: String,
        val deviceBinding: String,
        val issuedAt: Long,
        val expiresAt: Long,
        val sequence: Long,
        val codeId: String
    )

    fun installationId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getString(INSTALL_ID, null)
        if (!current.isNullOrBlank()) return current
        val created = UUID.randomUUID().toString()
        check(prefs.edit().putString(INSTALL_ID, created).commit()) {
            "ذخیره شناسه نصب در حافظه پایدار ناموفق بود."
        }
        return created
    }

    fun trustedPublicKey(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PUBLIC_KEY, null)

    fun fingerprint(publicKeyBase64: String): String {
        val bytes = Base64.getDecoder().decode(publicKeyBase64)
        return MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }
            .chunked(4).joinToString("-")
    }

    fun activate(
        context: Context,
        code: String,
        suppliedPublicKey: String?,
        suppliedFingerprint: String?
    ): LicensePayload? {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val pinned = prefs.getString(PUBLIC_KEY, null)
            val candidate = pinned ?: suppliedPublicKey?.trim()?.replace("\\s".toRegex(), "")
                ?: return null
            if (pinned == null) {
                val expected = suppliedFingerprint?.trim()?.replace("-", "")?.replace(":", "")?.uppercase()
                    ?: return null
                if (expected != fingerprint(candidate).replace("-", "")) return null
            } else if (!suppliedPublicKey.isNullOrBlank() &&
                suppliedPublicKey.trim().replace("\\s".toRegex(), "") != pinned) {
                return null
            }

            val parts = code.trim().split(".")
            if (parts.size != 2) return null
            val payloadBytes = Base64.getUrlDecoder().decode(parts[0])
            val signatureBytes = Base64.getUrlDecoder().decode(parts[1])
            val keyBytes = Base64.getDecoder().decode(candidate)
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(payloadBytes)
            if (!verifier.verify(signatureBytes)) return null

            val fields = String(payloadBytes, StandardCharsets.UTF_8).split("\n")
            if (fields.size != 7 || fields[0] != "ERL1") return null
            val payload = LicensePayload(
                username = fields[1],
                deviceBinding = fields[2],
                issuedAt = fields[3].toLong(),
                expiresAt = fields[4].toLong(),
                sequence = fields[5].toLong(),
                codeId = fields[6]
            )
            val now = System.currentTimeMillis()
            val previousUsername = prefs.getString(USERNAME, null)
            if (previousUsername != null && !previousUsername.equals(payload.username, ignoreCase = true)) return null
            if (!payload.username.matches(Regex("[A-Za-z0-9._-]{3,32}"))) return null
            if (payload.deviceBinding != installationId(context)) return null
            if (payload.sequence <= prefs.getLong(LAST_SEQUENCE, 0L)) return null
            if (payload.issuedAt > now + CLOCK_TOLERANCE_MS || payload.expiresAt <= now) return null
            if (payload.expiresAt <= payload.issuedAt || payload.expiresAt - payload.issuedAt > 10L * 366 * 24 * 60 * 60 * 1000) return null
            val lastTrusted = prefs.getLong(LAST_TIME, 0L)
            if (now + CLOCK_TOLERANCE_MS < lastTrusted) return null

            val persisted = prefs.edit()
                .putString(PUBLIC_KEY, candidate)
                .putLong(LAST_SEQUENCE, payload.sequence)
                .putLong(LAST_TIME, now)
                .putString(USERNAME, payload.username)
                .putLong(EXPIRES_AT, payload.expiresAt)
                .putString(CODE_ID, payload.codeId)
                .commit()
            if (!persisted) return null
            payload
        } catch (_: Exception) {
            null
        }
    }

    /** Locks the user edition after expiry; stored records are not changed or deleted. */
    fun isActive(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val expiry = prefs.getLong(EXPIRES_AT, 0L)
        val lastTrusted = prefs.getLong(LAST_TIME, 0L)
        if (expiry <= 0L || now + CLOCK_TOLERANCE_MS < lastTrusted || now >= expiry) return false
        if (now > lastTrusted) prefs.edit().putLong(LAST_TIME, now).apply()
        return true
    }

    fun licensedUsername(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(USERNAME, "").orEmpty()

    fun expiresAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(EXPIRES_AT, 0L)

    fun sequence(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(LAST_SEQUENCE, 0L)
}
