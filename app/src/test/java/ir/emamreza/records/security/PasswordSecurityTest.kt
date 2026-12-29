package ir.emamreza.records.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordSecurityTest {
    @Test
    fun requiresUpperLowerDigitAndSymbolGroups() {
        assertFalse(PasswordSecurity.validate("Short7!").valid)
        assertFalse(PasswordSecurity.validate("abcdefgh").valid)
        assertFalse(PasswordSecurity.validate("ABCDEFGH1!").valid)
        assertFalse(PasswordSecurity.validate("Abcdefgh!").valid)
        assertFalse(PasswordSecurity.validate("Abcdef12").valid)
        assertTrue(PasswordSecurity.validate("Abcdef12!").valid)
    }

    @Test
    fun passwordVerifierUsesSaltAndRejectsDifferentPasswords() {
        val first = PasswordSecurity.createVerifier("A-long-local-password-1!".toCharArray())
        val second = PasswordSecurity.createVerifier("A-long-local-password-1!".toCharArray())
        assertTrue(PasswordSecurity.verify("A-long-local-password-1!".toCharArray(), first))
        assertFalse(PasswordSecurity.verify("A-different-password-2!".toCharArray(), first))
        assertFalse(first.salt.contentEquals(second.salt))
        assertFalse(first.hash.contentEquals(second.hash))
    }

    @Test
    fun passwordVerifierRejectsShortPasswords() {
        var rejected = false
        try {
            PasswordSecurity.createVerifier("short".toCharArray())
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("Passwords shorter than eight characters must be rejected", rejected)
    }

    @Test
    fun encryptedBackupRoundTripsWithTheSamePassword() {
        val original = "local backup payload with Persian text: سامانه امام رضا".toByteArray(Charsets.UTF_8)
        val password = "Strong-Backup-2026!".toCharArray()
        val encrypted = PasswordSecurity.encryptBackup(original, password)
        val restored = PasswordSecurity.decryptBackup(encrypted, "Strong-Backup-2026!".toCharArray())
        assertArrayEquals(original, restored)
    }

    @Test
    fun streamingBackupRoundTripsAndRejectsTampering() {
        val original = ByteArray(128 * 1024) { (it % 239).toByte() }
        val password = "Streaming-Backup-2026!".toCharArray()
        val encryptedOutput = ByteArrayOutputStream()
        PasswordSecurity.encryptBackup(ByteArrayInputStream(original), encryptedOutput, password)
        val encrypted = encryptedOutput.toByteArray()

        val restoredOutput = ByteArrayOutputStream()
        PasswordSecurity.decryptBackup(
            ByteArrayInputStream(encrypted),
            restoredOutput,
            "Streaming-Backup-2026!".toCharArray()
        )
        assertArrayEquals(original, restoredOutput.toByteArray())

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        var rejected = false
        try {
            PasswordSecurity.decryptBackup(
                ByteArrayInputStream(tampered),
                ByteArrayOutputStream(),
                "Streaming-Backup-2026!".toCharArray()
            )
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("Streaming restore must reject modified data", rejected)
    }

    @Test
    fun rejectsWrongPasswordAndTamperedCiphertext() {
        val original = ByteArray(4096) { (it % 251).toByte() }
        val encrypted = PasswordSecurity.encryptBackup(original, "Correct-Password-1!".toCharArray())

        var wrongPasswordRejected = false
        try {
            PasswordSecurity.decryptBackup(encrypted, "Incorrect-Password-2!".toCharArray())
        } catch (_: Exception) {
            wrongPasswordRejected = true
        }
        assertTrue("Wrong password must not decrypt the backup", wrongPasswordRejected)

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        var tamperingRejected = false
        try {
            PasswordSecurity.decryptBackup(tampered, "Correct-Password-1!".toCharArray())
        } catch (_: Exception) {
            tamperingRejected = true
        }
        assertTrue("Modified backup must fail authentication", tamperingRejected)
    }
}
