package ir.emamreza.records.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.io.FileInputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the existing Room database before Room opens it.
 *
 * The random SQLCipher passphrase is wrapped by an Android Keystore AES-GCM key.
 * Plaintext migration uses a same-directory temporary file and keeps the original
 * database as a rollback copy until Room has opened and validated the encrypted DB.
 */
internal object DatabaseEncryption {
    private const val DATABASE_NAME = "emam_reza_cases.db"
    private const val PREFS = "database_encryption_v1"
    private const val WRAPPED_KEY = "wrapped_database_key"
    private const val KEY_ALIAS = "emamreza_room_database_wrapping_v1"
    private const val NONCE_SIZE = 12
    private const val TAG_BITS = 128
    private const val SQLITE_HEADER = "SQLite format 3\u0000"

    data class Prepared internal constructor(
        val factory: SupportSQLiteOpenHelper.Factory,
        private val databaseFile: File,
        private val plaintextBackup: File?,
        private val passphrase: ByteArray
    ) {
        fun complete() {
            plaintextBackup?.let {
                it.delete()
                deleteSidecars(it)
            }
        }

        fun rollback() {
            val backup = plaintextBackup ?: return
            if (backup.exists()) {
                CipherDatabase.deleteDatabase(databaseFile)
                check(backup.renameTo(databaseFile)) {
                    "بازگردانی پایگاه داده اصلی پس از خطای رمزگذاری ناموفق بود."
                }
            }
        }
    }

    @Synchronized
    fun prepare(
        context: Context,
        databaseName: String = DATABASE_NAME,
        prefsName: String = PREFS,
        keyAlias: String = KEY_ALIAS
    ): Prepared {
        System.loadLibrary("sqlcipher")
        val app = context.applicationContext
        val databaseFile = app.getDatabasePath(databaseName)
        val parent = checkNotNull(databaseFile.parentFile) { "مسیر پایگاه داده معتبر نیست." }
        check(parent.exists() || parent.mkdirs()) { "ساخت پوشه پایگاه داده ناموفق بود." }
        val backupFile = File(parent, "$databaseName.plaintext-backup")

        // Recover an interrupted rename before attempting another conversion.
        if (!databaseFile.exists() && backupFile.exists()) {
            check(backupFile.renameTo(databaseFile)) { "بازیابی نسخه اصلی پایگاه داده ناموفق بود." }
        }
        parent.listFiles()?.filter { it.name.startsWith("$databaseName-encrypted-") }?.forEach { stale ->
            stale.delete()
            deleteSidecars(stale)
        }

        val prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val rawKey = loadOrCreateDatabaseKey(app, databaseFile, prefs, keyAlias)
        val passphrase = Base64.encodeToString(rawKey, Base64.NO_WRAP).toByteArray(Charsets.UTF_8)
        rawKey.fill(0)

        var retainedBackup: File? = null
        if (databaseFile.exists()) {
            if (isPlaintextDatabase(databaseFile)) {
                check(!backupFile.exists()) {
                    "نسخه پشتیبان مهاجرت قبلی موجود است؛ برای جلوگیری از بازنویسی داده‌ها، عملیات متوقف شد."
                }
                encryptExistingDatabase(databaseFile, backupFile, passphrase, "$databaseName-encrypted-")
                retainedBackup = backupFile
            } else {
                // A previous process may have completed the atomic swap but not Room validation.
                try {
                    verifyEncryptedDatabase(databaseFile, passphrase)
                } catch (verificationFailure: Throwable) {
                    if (!backupFile.exists()) throw verificationFailure
                    CipherDatabase.deleteDatabase(databaseFile)
                    check(backupFile.renameTo(databaseFile)) {
                        "پایگاه داده رمزگذاری‌شده خراب است و بازگردانی نسخه اصلی نیز ناموفق بود."
                    }
                    encryptExistingDatabase(databaseFile, backupFile, passphrase, "$databaseName-encrypted-")
                }
                if (backupFile.exists()) retainedBackup = backupFile
            }
        }

        return Prepared(
            factory = SupportOpenHelperFactory(passphrase, null, true),
            databaseFile = databaseFile,
            plaintextBackup = retainedBackup,
            passphrase = passphrase
        )
    }

    private fun loadOrCreateDatabaseKey(
        context: Context,
        databaseFile: File,
        prefs: android.content.SharedPreferences,
        keyAlias: String
    ): ByteArray {
        val wrapped = prefs.getString(WRAPPED_KEY, null)
        if (!wrapped.isNullOrBlank()) {
            return unwrapKey(Base64.decode(wrapped, Base64.NO_WRAP), keyAlias)
        }

        if (databaseFile.exists() && !isPlaintextDatabase(databaseFile)) {
            throw IllegalStateException(
                "پایگاه داده رمزگذاری‌شده است اما کلید امن آن در دسترس نیست؛ فایل دست‌کاری یا حذف نمی‌شود."
            )
        }

        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encrypted = wrapKey(raw, keyAlias)
        check(prefs.edit().putString(WRAPPED_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "ذخیره کلید امن پایگاه داده ناموفق بود."
        }
        encrypted.fill(0)
        return raw
    }

    private fun wrappingKey(keyAlias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun wrapKey(rawKey: ByteArray, keyAlias: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(keyAlias))
        val encrypted = cipher.doFinal(rawKey)
        return cipher.iv + encrypted
    }

    private fun unwrapKey(wrapped: ByteArray, keyAlias: String): ByteArray {
        require(wrapped.size > NONCE_SIZE + 16) { "کلید رمزگذاری پایگاه داده معتبر نیست." }
        val nonce = wrapped.copyOfRange(0, NONCE_SIZE)
        val ciphertext = wrapped.copyOfRange(NONCE_SIZE, wrapped.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(keyAlias), GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(ciphertext)
    }

    private fun isPlaintextDatabase(file: File): Boolean {
        if (!file.isFile || file.length() < SQLITE_HEADER.length) return false
        val header = ByteArray(SQLITE_HEADER.length)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) return false
                offset += count
            }
        }
        return header.toString(Charsets.US_ASCII) == SQLITE_HEADER
    }

    private fun encryptExistingDatabase(
        source: File,
        backup: File,
        passphrase: ByteArray,
        tempPrefix: String
    ) {
        val encryptedTemp = File.createTempFile(tempPrefix, ".db", source.parentFile)
        var plain: CipherDatabase? = null
        try {
            plain = CipherDatabase.openDatabase(
                source.absolutePath,
                ByteArray(0),
                null,
                CipherDatabase.OPEN_READWRITE,
                null
            )
            val version = plain.rawQuery("PRAGMA user_version", null).use { cursor ->
                check(cursor.moveToFirst()) { "خواندن نسخه پایگاه داده ناموفق بود." }
                cursor.getInt(0)
            }
            // Never remove a WAL unless SQLite confirms it was fully checkpointed.
            val checkpointed = plain.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor ->
                check(cursor.moveToFirst()) { "بررسی WAL پایگاه داده ناموفق بود." }
                cursor.getInt(0) == 0
            }
            check(checkpointed) { "پایگاه داده هنوز فایل WAL در حال استفاده دارد؛ مهاجرت برای حفظ داده‌ها متوقف شد." }
            val journalMode = plain.rawQuery("PRAGMA journal_mode=DELETE", null).use { cursor ->
                check(cursor.moveToFirst()) { "تغییر حالت ثبت تراکنش پایگاه داده ناموفق بود." }
                cursor.getString(0)
            }
            check(journalMode.equals("delete", ignoreCase = true)) {
                "تغییر حالت ثبت تراکنش کامل نشد؛ فایل WAL حذف نخواهد شد."
            }
            val keyText = String(passphrase, Charsets.UTF_8).replace("'", "''")
            val pathText = encryptedTemp.absolutePath.replace("'", "''")
            plain.rawExecSQL("ATTACH DATABASE '$pathText' AS encrypted KEY '$keyText'")
            try {
                plain.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                plain.rawExecSQL("PRAGMA encrypted.user_version = $version")
            } finally {
                plain.rawExecSQL("DETACH DATABASE encrypted")
            }
            plain.close()
            plain = null
            deleteSidecars(source)
            verifyEncryptedDatabase(encryptedTemp, passphrase)

            check(source.renameTo(backup)) { "ایجاد نسخه بازگشت پایگاه داده ناموفق بود." }
            if (!encryptedTemp.renameTo(source)) {
                check(backup.renameTo(source)) { "بازگردانی پایگاه داده اصلی ناموفق بود." }
                throw IllegalStateException("جایگزینی امن پایگاه داده انجام نشد.")
            }
        } catch (failure: Throwable) {
            try { plain?.close() } catch (_: Exception) { }
            encryptedTemp.delete()
            deleteSidecars(encryptedTemp)
            throw failure
        }
    }

    private fun verifyEncryptedDatabase(file: File, passphrase: ByteArray) {
        val encrypted = CipherDatabase.openDatabase(
            file.absolutePath,
            passphrase,
            null,
            CipherDatabase.OPEN_READWRITE,
            null
        )
        try {
            val result = encrypted.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst()) { "بررسی سلامت پایگاه داده نتیجه‌ای نداشت." }
                cursor.getString(0)
            }
            check(result.equals("ok", ignoreCase = true)) { "بررسی سلامت پایگاه داده رمزگذاری‌شده ناموفق بود." }
            encrypted.rawQuery("SELECT count(*) FROM sqlite_master", null).use {
                check(it.moveToFirst()) { "خواندن ساختار پایگاه داده رمزگذاری‌شده ناموفق بود." }
            }
        } finally {
            encrypted.close()
        }
    }

    private fun deleteSidecars(file: File) {
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
        File(file.path + "-journal").delete()
    }
}
