package ir.emamreza.records.license

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ir.emamreza.records.security.OfflineLicenseSecurity
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.UUID
import java.util.Locale

object LicenseIssuerFactory {
    fun create(context: Context): LicenseIssuer = AdminLicenseIssuer(context.applicationContext)
}

private class AdminLicenseIssuer(private val context: Context) : LicenseIssuer {
    companion object {
        private const val KEY_ALIAS = "emamreza_admin_license_signing_v1"
        private const val MAX_LICENSES = 100_000
        private val ISSUE_LOCK = Any()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensureKey() {
        val store = keyStore()
        if (!store.containsAlias(KEY_ALIAS)) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                ).setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            generator.generateKeyPair()
        }
    }

    override fun publicKeyBase64(): String {
        ensureKey()
        val encoded = keyStore().getCertificate(KEY_ALIAS).publicKey.encoded
        return Base64.getEncoder().encodeToString(encoded)
    }

    override fun fingerprint(): String = OfflineLicenseSecurity.fingerprint(publicKeyBase64())

    override fun registeredCount(): Int = synchronized(ISSUE_LOCK) {
        val db = registry().openRegistry()
        db.rawQuery(
            "SELECT meta_value FROM registry_meta WHERE meta_key = 'registered_count'",
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0)
            else db.rawQuery("SELECT COUNT(*) FROM registered_users", null).use { count ->
                check(count.moveToFirst()) { "خواندن تعداد مجوزهای ثبت‌شده ناموفق بود." }
                count.getInt(0)
            }
        }
    }

    override fun issueCode(username: String, deviceBinding: String, expiresAt: Long, sequence: Long): String =
        synchronized(ISSUE_LOCK) {
            require(username.matches(Regex("[A-Za-z0-9._-]{3,32}"))) { "نام کاربری باید ۳ تا ۳۲ نویسه انگلیسی باشد." }
            require(deviceBinding.matches(Regex("[A-Fa-f0-9-]{20,64}"))) { "شناسه دستگاه معتبر نیست." }
            require(expiresAt > System.currentTimeMillis()) { "تاریخ پایان اعتبار باید در آینده باشد." }
            require(sequence > 0) { "شماره مجوز باید بزرگ‌تر از صفر باشد." }

            val normalizedUsername = username.lowercase(Locale.ROOT)
            val usernameHash = usernameHash(normalizedUsername)
            val db = registry().openRegistry()
            db.beginTransaction()
            try {
                val existingSequence = db.rawQuery(
                    "SELECT sequence FROM registered_users WHERE username_hash = ?",
                    arrayOf(usernameHash)
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
                val registered = db.rawQuery(
                    "SELECT meta_value FROM registry_meta WHERE meta_key = 'registered_count'",
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0)
                    else db.rawQuery("SELECT COUNT(*) FROM registered_users", null).use { count ->
                        check(count.moveToFirst()) { "خواندن ظرفیت مجوزها ناموفق بود." }
                        count.getInt(0)
                    }
                }
                if (existingSequence == null && registered >= MAX_LICENSES) {
                    throw IllegalStateException("ظرفیت ۱۰۰٬۰۰۰ مجوز مستقل تکمیل شده است.")
                }
                require(sequence > (existingSequence ?: 0L)) {
                    "شماره مجوز باید از آخرین شماره صادرشده بیشتر باشد."
                }

                ensureKey()
                val issuedAt = System.currentTimeMillis()
                val codeId = UUID.randomUUID().toString()
                val payload = listOf("ERL1", username, deviceBinding, issuedAt.toString(), expiresAt.toString(), sequence.toString(), codeId)
                    .joinToString("\n")
                val bytes = payload.toByteArray(StandardCharsets.UTF_8)
                val privateKey = keyStore().getKey(KEY_ALIAS, null) as java.security.PrivateKey
                val signer = Signature.getInstance("SHA256withECDSA")
                signer.initSign(privateKey)
                signer.update(bytes)
                val code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + "." +
                    Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign())

                val values = ContentValues().apply {
                    put("username_hash", usernameHash)
                    put("sequence", sequence)
                }
                check(db.insertWithOnConflict("registered_users", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                    "ثبت سابقه صدور مجوز ناموفق بود؛ کد صادرشده را تحویل ندهید."
                }
                if (existingSequence == null) {
                    val countValues = ContentValues().apply {
                        put("meta_key", "registered_count")
                        put("meta_value", (registered + 1).toString())
                    }
                    check(db.insertWithOnConflict("registry_meta", null, countValues, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                        "به‌روزرسانی ظرفیت ثبت‌شده ناموفق بود؛ کد صادرشده را تحویل ندهید."
                    }
                }
                db.setTransactionSuccessful()
                code
            } finally {
                db.endTransaction()
            }
        }

    private val registryDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { LicenseRegistryDatabase(context) }

    private fun registry(): LicenseRegistryDatabase = registryDatabase

    private fun usernameHash(username: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(username.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** Indexed SQLite registry: avoids rewriting a large preferences set for every issued license. */
private class LicenseRegistryDatabase(context: Context) :
    SQLiteOpenHelper(context, "emamreza_license_registry.db", null, 1) {

    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE registered_users (" +
                "username_hash TEXT NOT NULL PRIMARY KEY, " +
                "sequence INTEGER NOT NULL)"
        )
        db.execSQL("CREATE TABLE registry_meta (meta_key TEXT NOT NULL PRIMARY KEY, meta_value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun openRegistry(): SQLiteDatabase =
        super.getWritableDatabase().also(::migrateLegacyPreferences)

    private fun migrateLegacyPreferences(db: SQLiteDatabase) {
        val migrated = db.rawQuery(
            "SELECT 1 FROM registry_meta WHERE meta_key = 'legacy_preferences_migrated'",
            null
        ).use { it.moveToFirst() }
        if (migrated) return

        synchronized(this) {
            val checkedAgain = db.rawQuery(
                "SELECT 1 FROM registry_meta WHERE meta_key = 'legacy_preferences_migrated'",
                null
            ).use { it.moveToFirst() }
            if (checkedAgain) return

            val prefs = appContext.getSharedPreferences("emamreza_admin_license_registry", Context.MODE_PRIVATE)
            val legacyUsers = prefs.getStringSet("registered_usernames", emptySet())?.toList().orEmpty()
            db.beginTransaction()
            try {
                legacyUsers.forEach { legacyName ->
                    val normalized = legacyName.lowercase(Locale.ROOT)
                    val hash = MessageDigest.getInstance("SHA-256")
                        .digest(normalized.toByteArray(StandardCharsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val values = ContentValues().apply {
                        put("username_hash", hash)
                        put("sequence", prefs.getLong("sequence_$normalized", prefs.getLong("sequence_$legacyName", 0L)))
                    }
                    db.insertWithOnConflict("registered_users", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                val marker = ContentValues().apply {
                    put("meta_key", "legacy_preferences_migrated")
                    put("meta_value", "1")
                }
                db.insertWithOnConflict("registry_meta", null, marker, SQLiteDatabase.CONFLICT_REPLACE)
                val count = db.rawQuery("SELECT COUNT(*) FROM registered_users", null).use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getInt(0)
                }
                val countValues = ContentValues().apply {
                    put("meta_key", "registered_count")
                    put("meta_value", count.toString())
                }
                db.insertWithOnConflict("registry_meta", null, countValues, SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
