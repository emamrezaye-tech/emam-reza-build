package ir.emamreza.records.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS foreign_records (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            fullName TEXT NOT NULL, fatherName TEXT NOT NULL DEFAULT '',
            uniqueId TEXT NOT NULL DEFAULT '', foreignerNumber TEXT NOT NULL DEFAULT '',
            mobile TEXT NOT NULL DEFAULT '', relativesMobile TEXT NOT NULL DEFAULT '',
            phoneSerial1 TEXT NOT NULL DEFAULT '', phoneSerial2 TEXT NOT NULL DEFAULT '',
            residenceAddress TEXT NOT NULL DEFAULT '', occupation TEXT NOT NULL DEFAULT '',
            workAddress TEXT NOT NULL DEFAULT '', gender TEXT NOT NULL DEFAULT '',
            maritalStatus TEXT NOT NULL DEFAULT '', childrenCount TEXT NOT NULL DEFAULT '',
            legalStatus TEXT NOT NULL DEFAULT '', passportNumber TEXT NOT NULL DEFAULT '',
            serviceStatus TEXT NOT NULL DEFAULT '', amayeshCardNumber TEXT NOT NULL DEFAULT '',
            amayeshType TEXT NOT NULL DEFAULT '', familyStatus TEXT NOT NULL DEFAULT '',
            bankCards TEXT NOT NULL DEFAULT '', usedPhoneNumbers TEXT NOT NULL DEFAULT '',
            hostFullName TEXT NOT NULL DEFAULT '', hostFatherName TEXT NOT NULL DEFAULT '',
            hostNationalId TEXT NOT NULL DEFAULT '', hostAddress TEXT NOT NULL DEFAULT '',
            facePhotoUri TEXT NOT NULL DEFAULT '', createdAt INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS observations (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            shape TEXT NOT NULL DEFAULT '', estimatedAltitude TEXT NOT NULL DEFAULT '',
            lightDescription TEXT NOT NULL DEFAULT '', observedPath TEXT NOT NULL DEFAULT '',
            observationPlace TEXT NOT NULL DEFAULT '', soundDescription TEXT NOT NULL DEFAULT '',
            latitude TEXT NOT NULL DEFAULT '', longitude TEXT NOT NULL DEFAULT '',
            notes TEXT NOT NULL DEFAULT '', mediaUris TEXT NOT NULL DEFAULT '',
            createdAt INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS attachments (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            ownerType TEXT NOT NULL, ownerId INTEGER NOT NULL,
            displayName TEXT NOT NULL, mimeType TEXT NOT NULL DEFAULT 'application/octet-stream',
            contentUri TEXT NOT NULL, createdAt INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_attachments_ownerType_ownerId ON attachments(ownerType, ownerId)")
    }
}

private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS virtual_space_records (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            fullName TEXT NOT NULL DEFAULT '',
            mobile TEXT NOT NULL DEFAULT '',
            publishingPlatform TEXT NOT NULL DEFAULT '',
            userId TEXT NOT NULL DEFAULT '',
            topic TEXT NOT NULL DEFAULT '',
            description TEXT NOT NULL DEFAULT '',
            createdAt INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_virtual_space_records_createdAt ON virtual_space_records(createdAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_virtual_space_records_fullName ON virtual_space_records(fullName)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_virtual_space_records_publishingPlatform ON virtual_space_records(publishingPlatform)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_virtual_space_records_userId ON virtual_space_records(userId)")
    }
}

private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS user_accounts (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            username TEXT NOT NULL,
            passwordSalt BLOB NOT NULL,
            passwordHash BLOB NOT NULL,
            createdAt INTEGER NOT NULL,
            expiresAt INTEGER NOT NULL,
            enabled INTEGER NOT NULL,
            lastLoginAt INTEGER NOT NULL,
            deviceBinding TEXT NOT NULL
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_user_accounts_username ON user_accounts(username)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS user_audit_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            userId INTEGER NOT NULL,
            usernameSnapshot TEXT NOT NULL,
            feature TEXT NOT NULL,
            action TEXT NOT NULL,
            occurredAt INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_user_audit_events_userId_occurredAt ON user_audit_events(userId, occurredAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_user_audit_events_feature_action_occurredAt ON user_audit_events(feature, action, occurredAt)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS license_state (
            id INTEGER NOT NULL PRIMARY KEY,
            username TEXT NOT NULL,
            deviceBinding TEXT NOT NULL,
            expiresAt INTEGER NOT NULL,
            lastTrustedWallTime INTEGER NOT NULL,
            activationCodeId TEXT NOT NULL
        )""")
    }
}

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE case_records ADD COLUMN gender TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN receivingOfficer TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN arrestTime TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN vehicleKind TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN vehicleColor TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN carPlateTwoDigits TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN carPlateThreeDigits TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN carPlateLetter TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN carPlateIranCode TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN motorcycleKind TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN motorcycleColor TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN motorcyclePlateIranCode TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN motorcyclePlateNumber TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN arrestTopics TEXT NOT NULL DEFAULT ''")
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE case_records ADD COLUMN relativesPhones TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN homeAddress TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN vehicle TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN capturingUnit TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE case_records ADD COLUMN facePhotoUri TEXT NOT NULL DEFAULT ''")
    }
}

@Database(
    entities = [CaseRecord::class, ForeignRecord::class, ObservationRecord::class, VirtualSpaceRecord::class, AttachmentRecord::class, UserAccount::class, UserAuditEvent::class, LicenseState::class],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun caseDao(): CaseDao
    abstract fun foreignRecordDao(): ForeignRecordDao
    abstract fun observationDao(): ObservationDao
    abstract fun virtualSpaceDao(): VirtualSpaceDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun userManagementDao(): UserManagementDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val prepared = DatabaseEncryption.prepare(context.applicationContext)
                    val database = Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        "emam_reza_cases.db"
                    )
                        .openHelperFactory(prepared.factory)
                        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                        .build()
                    try {
                        val integrity = database.openHelper.writableDatabase
                            .query("PRAGMA integrity_check").use { cursor ->
                                check(cursor.moveToFirst()) { "بررسی سلامت پایگاه داده ناموفق بود." }
                                cursor.getString(0)
                            }
                        check(integrity.equals("ok", ignoreCase = true)) { "پایگاه داده پس از مهاجرت سالم نیست." }
                        prepared.complete()
                        database.also { INSTANCE = it }
                    } catch (failure: Throwable) {
                        database.close()
                        prepared.rollback()
                        throw IllegalStateException("بازکردن پایگاه داده امن ناموفق بود؛ نسخه قبلی حفظ شد.", failure)
                    }
                }
            }
    }
}
