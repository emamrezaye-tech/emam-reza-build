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
        return Base64.getEncoder().encodeToString(keyStore().getCertificate(KEY_ALIAS).publicKey.encoded)
    }

    override fun fingerprint(): String = OfflineLicenseSecurity.fingerprint(publicKeyBase64())

    override fun registeredCount(): Long = synchronized(ISSUE_LOCK) {
        val db = registry().openRegistry()
        readMetaLong(db, "cycle_issued", readMeta(db, "registered_count", 0).toLong())
    }

    override fun currentCycle(): Int = synchronized(ISSUE_LOCK) {
        readMeta(registry().openRegistry(), "cycle_number", 1)
    }

    override fun userSummaries(query: String, limit: Int): List<LicenseUserSummary> = synchronized(ISSUE_LOCK) {
        val db = registry().openRegistry()
        db.rawQuery(
            "SELECT username, issue_count, last_issued_at, last_cycle FROM registered_users " +
                "WHERE username LIKE ? COLLATE NOCASE ORDER BY last_issued_at DESC LIMIT ?",
            arrayOf("%" + query.trim() + "%", limit.coerceIn(1, 2000).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(LicenseUserSummary(
                        username = cursor.getString(0).ifBlank { "کاربر قدیمی" },
                        issuedCount = cursor.getLong(1),
                        lastIssuedAt = cursor.getLong(2),
                        lastCycle = cursor.getInt(3)
                    ))
                }
            }
        }
    }

    override fun issueHistory(username: String, limit: Int): List<LicenseIssueHistory> = synchronized(ISSUE_LOCK) {
        val hash = usernameHash(username.trim().lowercase(Locale.ROOT))
        registry().openRegistry().rawQuery(
            "SELECT sequence, issued_at, expires_at FROM license_issue_history " +
                "WHERE username_hash = ? ORDER BY issued_at DESC LIMIT ?",
            arrayOf(hash, limit.coerceIn(1, 5000).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    LicenseIssueHistory(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))
                )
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
                val existing = db.rawQuery(
                    "SELECT sequence, issue_count FROM registered_users WHERE username_hash = ?",
                    arrayOf(usernameHash)
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else null }
                require(sequence > (existing?.first ?: 0L)) {
                    "شماره مجوز باید از آخرین شماره صادرشده برای این نام کاربری بیشتر باشد."
                }

                val cycle = readMeta(db, "cycle_number", 1)
                val cycleIssued = readMetaLong(db, "cycle_issued", readMeta(db, "registered_count", 0).toLong())
                val nextIssuedTotal = Math.addExact(cycleIssued, 1L)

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
                    put("username", username)
                    put("sequence", sequence)
                    put("issue_count", Math.addExact(existing?.second ?: 0L, 1L))
                    put("last_issued_at", issuedAt)
                    put("last_cycle", cycle)
                }
                check(db.insertWithOnConflict("registered_users", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                    "ثبت سابقه صدور مجوز ناموفق بود؛ کد صادرشده را تحویل ندهید."
                }
                val historyValues = ContentValues().apply {
                    put("username_hash", usernameHash)
                    put("username", username)
                    put("sequence", sequence)
                    put("issued_at", issuedAt)
                    put("expires_at", expiresAt)
                    put("code_id", codeId)
                }
                check(db.insert("license_issue_history", null, historyValues) != -1L) {
                    "ثبت تاریخچه صدور مجوز ناموفق بود؛ کد صادرشده را تحویل ندهید."
                }
                if (existing == null) writeMeta(db, "registered_count", readMeta(db, "registered_count", 0) + 1)
                writeMeta(db, "cycle_number", cycle)
                writeMetaLong(db, "cycle_issued", nextIssuedTotal)
                db.setTransactionSuccessful()
                code
            } finally {
                db.endTransaction()
            }
        }

    private val registryDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { LicenseRegistryDatabase(context) }
    private fun registry(): LicenseRegistryDatabase = registryDatabase

    private fun readMeta(db: android.database.sqlite.SQLiteDatabase, key: String, fallback: Int): Int =
        db.rawQuery("SELECT meta_value FROM registry_meta WHERE meta_key = ?", arrayOf(key)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).toIntOrNull() ?: fallback else fallback
        }

    private fun readMetaLong(db: android.database.sqlite.SQLiteDatabase, key: String, fallback: Long): Long =
        db.rawQuery("SELECT meta_value FROM registry_meta WHERE meta_key = ?", arrayOf(key)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).toLongOrNull() ?: fallback else fallback
        }

    private fun writeMetaLong(db: android.database.sqlite.SQLiteDatabase, key: String, value: Long) {
        val values = ContentValues().apply { put("meta_key", key); put("meta_value", value.toString()) }
        check(db.insertWithOnConflict("registry_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "ذخیره شمارنده صدور مجوز ناموفق بود."
        }
    }

    private fun writeMeta(db: android.database.sqlite.SQLiteDatabase, key: String, value: Int) {
        val values = ContentValues().apply { put("meta_key", key); put("meta_value", value.toString()) }
        check(db.insertWithOnConflict("registry_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "ذخیره شمارنده چرخه صدور مجوز ناموفق بود."
        }
    }

    private fun usernameHash(username: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(username.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

private class LicenseRegistryDatabase(context: Context) :
    SQLiteOpenHelper(context, "emamreza_license_registry.db", null, 3) {

    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE registered_users (" +
                "username_hash TEXT NOT NULL PRIMARY KEY, sequence INTEGER NOT NULL, " +
                "username TEXT NOT NULL DEFAULT '', issue_count INTEGER NOT NULL DEFAULT 0, " +
                "last_issued_at INTEGER NOT NULL DEFAULT 0, last_cycle INTEGER NOT NULL DEFAULT 1)"
        )
        db.execSQL("CREATE TABLE registry_meta (meta_key TEXT NOT NULL PRIMARY KEY, meta_value TEXT NOT NULL)")
        createIssueHistoryTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE registered_users ADD COLUMN username TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE registered_users ADD COLUMN issue_count INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE registered_users ADD COLUMN last_issued_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE registered_users ADD COLUMN last_cycle INTEGER NOT NULL DEFAULT 1")
            db.execSQL("UPDATE registered_users SET issue_count = CASE WHEN sequence > 0 THEN sequence ELSE 1 END")
        }
        if (oldVersion < 3) createIssueHistoryTable(db)
    }

    private fun createIssueHistoryTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS license_issue_history (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, username_hash TEXT NOT NULL, " +
                "username TEXT NOT NULL, sequence INTEGER NOT NULL, issued_at INTEGER NOT NULL, " +
                "expires_at INTEGER NOT NULL, code_id TEXT NOT NULL UNIQUE)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_license_issue_history_user ON license_issue_history(username_hash, issued_at DESC)")
    }

    fun openRegistry(): SQLiteDatabase = super.getWritableDatabase().also(::migrateLegacyPreferences)

    private fun migrateLegacyPreferences(db: SQLiteDatabase) {
        val migrated = db.rawQuery("SELECT 1 FROM registry_meta WHERE meta_key = 'legacy_preferences_migrated'", null).use { it.moveToFirst() }
        synchronized(this) {
            val prefs = appContext.getSharedPreferences("emamreza_admin_license_registry", Context.MODE_PRIVATE)
            val legacyUsers = prefs.getStringSet("registered_usernames", emptySet())?.toList().orEmpty()
            if (migrated) {
                legacyUsers.forEach { legacyName ->
                    val normalized = legacyName.lowercase(Locale.ROOT)
                    val hash = MessageDigest.getInstance("SHA-256")
                        .digest(normalized.toByteArray(StandardCharsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val values = ContentValues().apply { put("username", legacyName) }
                    db.update("registered_users", values, "username_hash = ? AND username = ''", arrayOf(hash))
                }
                return
            }
            db.beginTransaction()
            try {
                legacyUsers.forEach { legacyName ->
                    val normalized = legacyName.lowercase(Locale.ROOT)
                    val hash = MessageDigest.getInstance("SHA-256")
                        .digest(normalized.toByteArray(StandardCharsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val values = ContentValues().apply {
                        put("username_hash", hash)
                        val oldSequence = prefs.getLong("sequence_$normalized", prefs.getLong("sequence_$legacyName", 0L))
                        put("sequence", oldSequence)
                        put("username", legacyName)
                        put("issue_count", maxOf(1L, oldSequence).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    }
                    db.insertWithOnConflict("registered_users", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                val marker = ContentValues().apply { put("meta_key", "legacy_preferences_migrated"); put("meta_value", "1") }
                db.insertWithOnConflict("registry_meta", null, marker, SQLiteDatabase.CONFLICT_REPLACE)
                val count = db.rawQuery("SELECT COUNT(*) FROM registered_users", null).use { cursor ->
                    check(cursor.moveToFirst()); cursor.getInt(0)
                }
                val values = ContentValues().apply { put("meta_key", "registered_count"); put("meta_value", count.toString()) }
                db.insertWithOnConflict("registry_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                val cycleUsed = ContentValues().apply { put("meta_key", "cycle_issued"); put("meta_value", count.toString()) }
                db.insertWithOnConflict("registry_meta", null, cycleUsed, SQLiteDatabase.CONFLICT_REPLACE)
                val cycle = ContentValues().apply { put("meta_key", "cycle_number"); put("meta_value", "1") }
                db.insertWithOnConflict("registry_meta", null, cycle, SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
