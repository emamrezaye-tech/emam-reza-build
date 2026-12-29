package ir.emamreza.records.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase as PlatformDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream
import java.security.KeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionMigrationTest {
    private lateinit var context: Context
    private lateinit var databaseFile: java.io.File

    private val testDatabaseName = "emamreza_migration_test_only.db"
    private val testPrefsName = "database_encryption_migration_test_only"
    private val testKeyAlias = "emamreza_migration_test_wrapping_only"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseFile = context.getDatabasePath(testDatabaseName)
        resetTestDatabase()
    }

    @After
    fun tearDown() {
        resetTestDatabase()
    }

    @Test
    fun plaintextRoomDatabaseIsEncryptedAndRowsSurviveMigration() {
        createLegacyPlaintextDatabase()
        val prepared = DatabaseEncryption.prepare(context, testDatabaseName, testPrefsName, testKeyAlias)
        val helper = prepared.factory.create(configuration())

        try {
            val value = helper.writableDatabase.query("SELECT payload FROM migration_probe").use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getString(0)
            }
            assertEquals("رکورد آزمایشی", value)
            assertEncryptedHeader()
        } finally {
            helper.close()
        }

        // Simulate a Room-open/schema-validation failure: the old database must be restorable.
        prepared.rollback()
        assertPlaintextHeader()
        PlatformDatabase.openDatabase(databaseFile.path, null, PlatformDatabase.OPEN_READONLY).use { plain ->
            plain.rawQuery("SELECT payload FROM migration_probe", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("رکورد آزمایشی", cursor.getString(0))
            }
        }
    }

    @Test
    fun encryptedDatabaseCanBeReopenedAndCommittedWithoutPlaintextBackup() {
        createLegacyPlaintextDatabase()
        val first = DatabaseEncryption.prepare(context, testDatabaseName, testPrefsName, testKeyAlias)
        val firstHelper = first.factory.create(configuration())
        firstHelper.writableDatabase
        firstHelper.close()
        first.complete()

        assertEncryptedHeader()
        assertFalse(java.io.File(databaseFile.parentFile, "$testDatabaseName.plaintext-backup").exists())

        val second = DatabaseEncryption.prepare(context, testDatabaseName, testPrefsName, testKeyAlias)
        val secondHelper = second.factory.create(configuration())
        try {
            val value = secondHelper.writableDatabase
                .query("SELECT payload FROM migration_probe").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    cursor.getString(0)
                }
            assertEquals("رکورد آزمایشی", value)
        } finally {
            secondHelper.close()
        }
        second.complete()
    }

    private fun createLegacyPlaintextDatabase() {
        val legacy = context.openOrCreateDatabase(testDatabaseName, Context.MODE_PRIVATE, null)
        legacy.execSQL("CREATE TABLE migration_probe (id INTEGER PRIMARY KEY NOT NULL, payload TEXT NOT NULL)")
        legacy.execSQL("INSERT INTO migration_probe (id, payload) VALUES (1, 'رکورد آزمایشی')")
        legacy.version = 6
        legacy.close()
        assertPlaintextHeader()
    }

    private fun configuration(): SupportSQLiteOpenHelper.Configuration =
        SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(testDatabaseName)
            .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

    private fun assertEncryptedHeader() {
        val header = ByteArray(16)
        FileInputStream(databaseFile).use { input -> assertEquals(16, input.read(header)) }
        assertFalse(header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))
    }

    private fun assertPlaintextHeader() {
        val header = ByteArray(16)
        FileInputStream(databaseFile).use { input -> assertEquals(16, input.read(header)) }
        assertTrue(header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))
    }

    private fun resetTestDatabase() {
        context.deleteDatabase(testDatabaseName)
        context.getSharedPreferences(testPrefsName, Context.MODE_PRIVATE)
            .edit().clear().commit()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(testKeyAlias)) {
            keyStore.deleteEntry(testKeyAlias)
        }
        databaseFile.parentFile?.listFiles()?.filter {
            it.name.startsWith("$testDatabaseName-encrypted-") ||
                it.name.startsWith("$testDatabaseName.plaintext-backup")
        }?.forEach { it.delete() }
    }
}
