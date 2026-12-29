package ir.emamreza.records.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PasswordSecurityStreamingTest {
    private val password = "Strong#Pass123".toCharArray()

    @Test
    fun streamingBackupRoundTripsLargePayloadWithoutLoadingApi() {
        val plain = ByteArray(5 * 1024 * 1024) { index -> (index * 31).toByte() }
        val encrypted = ByteArrayOutputStream()
        var progressCalls = 0

        PasswordSecurity.encryptBackup(
            ByteArrayInputStream(plain),
            encrypted,
            password.copyOf()
        ) { progressCalls++ }

        assertTrue("Encryption should report progress for a large archive", progressCalls > 1)
        val restored = ByteArrayOutputStream()
        PasswordSecurity.decryptBackup(
            ByteArrayInputStream(encrypted.toByteArray()),
            restored,
            password.copyOf()
        )

        assertArrayEquals(plain, restored.toByteArray())
    }

    @Test(expected = Exception::class)
    fun streamingRestoreRejectsWrongPassword() {
        val encrypted = ByteArrayOutputStream()
        PasswordSecurity.encryptBackup(
            ByteArrayInputStream("backup payload".toByteArray()),
            encrypted,
            password.copyOf()
        )

        PasswordSecurity.decryptBackup(
            ByteArrayInputStream(encrypted.toByteArray()),
            ByteArrayOutputStream(),
            "Wrong#Pass123".toCharArray()
        )
    }

    @Test(expected = Exception::class)
    fun streamingRestoreRejectsTamperedCiphertext() {
        val encrypted = ByteArrayOutputStream()
        PasswordSecurity.encryptBackup(
            ByteArrayInputStream("backup payload".toByteArray()),
            encrypted,
            password.copyOf()
        )
        val tampered = encrypted.toByteArray()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()

        PasswordSecurity.decryptBackup(
            ByteArrayInputStream(tampered),
            ByteArrayOutputStream(),
            password.copyOf()
        )
    }
}
