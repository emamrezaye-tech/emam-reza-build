package ir.emamreza.records.security

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttachmentFileEncryptionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private val testKeyAlias = "emamreza_attachment_test_key_v1"

    @Before
    fun setUp() {
        directory = File(context.filesDir, "attachments/test-only").apply { mkdirs() }
        directory.listFiles()?.forEach { it.delete() }
    }

    @Test
    fun privateAttachmentIsEncryptedAtRestAndCanBeReadBack() {
        val original = "پیوست محرمانه آزمایشی".toByteArray(Charsets.UTF_8)
        val file = File(directory, "roundtrip.bin")
        AttachmentFileEncryption.encryptFrom(context, ByteArrayInputStream(original), file, testKeyAlias)

        val header = ByteArray(4)
        FileInputStream(file).use { assertTrue(it.read(header) == 4) }
        assertArrayEquals(byteArrayOf(0x45, 0x52, 0x41, 0x46), header)
        val restored = AttachmentFileEncryption.openInputStream(context, Uri.fromFile(file), testKeyAlias).use { it.readBytes() }
        assertArrayEquals(original, restored)
    }

    @Test
    fun legacyPrivatePlaintextIsMigratedBeforeBeingReturned() {
        val original = "legacy attachment".toByteArray(Charsets.UTF_8)
        val file = File(directory, "legacy.bin")
        FileOutputStream(file).use { it.write(original) }

        val restored = AttachmentFileEncryption.openInputStream(context, Uri.fromFile(file), testKeyAlias).use { it.readBytes() }
        assertArrayEquals(original, restored)
        val header = ByteArray(4)
        FileInputStream(file).use { assertTrue(it.read(header) == 4) }
        assertArrayEquals(byteArrayOf(0x45, 0x52, 0x41, 0x46), header)
    }

    @Test
    fun backupReadOfLegacyPrivateFileDoesNotRunHiddenMigration() {
        val original = ByteArray(2 * 1024 * 1024 + 19) { (it * 7).toByte() }
        val file = File(directory, "legacy-backup-read.bin")
        FileOutputStream(file).use { it.write(original) }

        val copied = AttachmentFileEncryption.openInputStream(
            context, Uri.fromFile(file), testKeyAlias, migrateLegacy = false
        ).use { it.readBytes() }

        assertArrayEquals(original, copied)
        val header = ByteArray(4)
        FileInputStream(file).use { assertTrue(it.read(header) == 4) }
        assertFalse("Backup must not silently rewrite the original legacy attachment", header.contentEquals(byteArrayOf(0x45, 0x52, 0x41, 0x46)))
    }

    @Test
    fun largeAttachmentStreamsInChunksAndReportsRealByteProgress() {
        val original = ByteArray(3 * 1024 * 1024 + 17) { index -> (index * 17).toByte() }
        val file = File(directory, "large-progress.bin")
        val reported = mutableListOf<Long>()

        AttachmentFileEncryption.encryptFrom(
            context,
            ByteArrayInputStream(original),
            file,
            testKeyAlias
        ) { bytes -> reported.add(bytes) }

        assertTrue("Large attachment should report progress more than once", reported.size > 1)
        assertTrue("Reported byte count must reach the actual source size", reported.last() == original.size.toLong())
        val restored = AttachmentFileEncryption.openInputStream(context, Uri.fromFile(file), testKeyAlias).use { it.readBytes() }
        assertArrayEquals(original, restored)
    }

    @Test
    fun modifiedCiphertextIsRejected() {
        val file = File(directory, "tampered.bin")
        AttachmentFileEncryption.encryptFrom(context, ByteArrayInputStream(ByteArray(4096) { it.toByte() }), file, testKeyAlias)
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)

        var rejected = false
        try {
            AttachmentFileEncryption.openInputStream(context, Uri.fromFile(file), testKeyAlias).use { it.readBytes() }
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("Tampered encrypted attachment must not be returned as valid data", rejected)
    }
}
