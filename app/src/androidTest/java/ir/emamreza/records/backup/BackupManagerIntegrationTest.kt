package ir.emamreza.records.backup

import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.emamreza.records.data.AppDatabase
import ir.emamreza.records.data.AttachmentRecord
import ir.emamreza.records.data.CaseRecord
import ir.emamreza.records.security.AttachmentFileEncryption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupManagerIntegrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val password = "Strong#Pass123".toCharArray()

    @Test
    fun peopleBackupRestoresAllMediaAndRemapsAttachmentOwnerWhenIdsCollide() = runBlocking {
        val sourceDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        val sourceMedia = File(context.cacheDir, "backup-integration-source.bin")
        val backupFile = File(context.cacheDir, "backup-integration-test.erbackup")
        val mediaBytes = ByteArray(2 * 1024 * 1024 + 31) { index -> (index * 13).toByte() }
        val importedFiles = mutableListOf<File>()
        try {
            sourceMedia.writeBytes(mediaBytes)
            val sourceUri = Uri.fromFile(sourceMedia).toString()
            val sourceId = sourceDb.caseDao().insert(
                CaseRecord(fullName = "پرونده آزمایشی", facePhotoUri = sourceUri)
            )
            sourceDb.attachmentDao().insert(
                AttachmentRecord(
                    ownerType = "person",
                    ownerId = sourceId,
                    displayName = "مدرک-آزمایشی.bin",
                    contentUri = sourceUri
                )
            )

            val progress = mutableListOf<String>()
            val created = BackupManager.createBackup(
                context, sourceDb, BackupScope.PEOPLE, Uri.fromFile(backupFile), password.copyOf()
            ) { progress.add(it) }

            assertEquals(1, created.records)
            assertEquals(2, created.attachments)
            assertTrue("Backup should report a final 100 percent state", progress.any { it.startsWith("[100%]") })
            assertTrue(backupFile.isFile && backupFile.length() > 0)

            // Force an ID collision in the destination database. Restored attachment rows
            // must point to the newly inserted imported record, not this existing record.
            targetDb.caseDao().insert(CaseRecord(id = sourceId, fullName = "اطلاعات موجود"))
            val restoredProgress = mutableListOf<String>()
            val restored = BackupManager.restoreBackup(
                context, targetDb, Uri.fromFile(backupFile), password.copyOf()
            ) { restoredProgress.add(it) }

            assertEquals(1, restored.records)
            assertEquals(2, restored.attachments)
            assertTrue("Restore should report a final 100 percent state", restoredProgress.any { it.startsWith("[100%]") })

            val allRecords = targetDb.caseDao().observeAll().first()
            assertEquals(2, allRecords.size)
            val imported = allRecords.single { it.fullName == "پرونده آزمایشی" }
            assertTrue(imported.id != sourceId)
            val restoredFaceUri = Uri.parse(imported.facePhotoUri)
            importedFiles.add(File(restoredFaceUri.path!!))
            val restoredFace = AttachmentFileEncryption.openInputStream(
                context, restoredFaceUri
            ).use { it.readBytes() }
            assertArrayEquals(mediaBytes, restoredFace)

            val attachments = targetDb.attachmentDao().getForOwner("person", imported.id)
            assertEquals(1, attachments.size)
            val restoredAttachmentUri = Uri.parse(attachments.single().contentUri)
            importedFiles.add(File(restoredAttachmentUri.path!!))
            val restoredAttachment = AttachmentFileEncryption.openInputStream(
                context, restoredAttachmentUri
            ).use { it.readBytes() }
            assertArrayEquals(mediaBytes, restoredAttachment)
            assertEquals(0, targetDb.attachmentDao().getForOwner("person", sourceId).size)
        } finally {
            importedFiles.forEach { it.delete() }
            sourceDb.close()
            targetDb.close()
            sourceMedia.delete()
            backupFile.delete()
        }
    }

    @Test
    fun backupWithMissingAttachmentFailsBeforeCreatingDestinationArchive() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        val missing = File(context.cacheDir, "this-file-must-not-exist-${System.nanoTime()}.bin")
        val backupFile = File(context.cacheDir, "backup-missing-attachment.erbackup")
        backupFile.delete()
        try {
            val uri = Uri.fromFile(missing).toString()
            db.caseDao().insert(CaseRecord(fullName = "پرونده دارای پیوست مفقود", facePhotoUri = uri))
            var failed = false
            try {
                BackupManager.createBackup(
                    context, db, BackupScope.PEOPLE, Uri.fromFile(backupFile), password.copyOf()
                )
            } catch (_: Exception) {
                failed = true
            }
            assertTrue("An unavailable attachment must fail the whole backup", failed)
            assertFalse("A partial archive must not be created", backupFile.exists())
        } finally {
            db.close()
            backupFile.delete()
        }
    }
}
