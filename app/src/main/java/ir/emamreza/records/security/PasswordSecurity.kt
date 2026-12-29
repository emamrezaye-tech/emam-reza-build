package ir.emamreza.records.security

import java.nio.ByteBuffer
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Shared password policy for app unlock and backup encryption. */
object PasswordSecurity {
    const val MIN_LENGTH = 8
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val KEY_BITS = 256
    private const val PBKDF2_ITERATIONS = 310_000
    private const val BACKUP_MAGIC = 0x45525A41
    private const val BACKUP_VERSION: Byte = 1

    data class Validation(val valid: Boolean, val message: String)
    data class PasswordVerifier(val salt: ByteArray, val hash: ByteArray)

    fun validate(password: CharSequence): Validation {
        val hasUpper = password.any { it in 'A'..'Z' }
        val hasLower = password.any { it in 'a'..'z' }
        val hasDigit = password.any { it in '0'..'9' }
        val hasSymbol = password.any { it.code in 33..126 && !it.isLetterOrDigit() }
        val valid = password.length >= MIN_LENGTH && hasUpper && hasLower && hasDigit && hasSymbol
        return if (valid) {
            Validation(true, "رمز عبور قابل قبول است.")
        } else {
            Validation(false, "رمز باید حداقل ۸ نویسه و شامل حرف بزرگ و کوچک انگلیسی، عدد و علامت باشد.")
        }
    }

    /** Create a salted PBKDF2 verifier; do not store the raw password. */
    fun createVerifier(password: CharArray): PasswordVerifier {
        require(validate(String(password)).valid) { validate(String(password)).message }
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        return PasswordVerifier(salt, derive(password, salt))
    }

    fun verify(password: CharArray, verifier: PasswordVerifier): Boolean =
        MessageDigest.isEqual(derive(password, verifier.salt), verifier.hash)

    /** AES-256-GCM backup format: magic, version, salt, nonce, ciphertext+tag. */
    fun encryptBackup(plainBytes: ByteArray, password: CharArray): ByteArray {
        require(validate(String(password)).valid) { validate(String(password)).message }
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(NONCE_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive(password, salt), "AES"), GCMParameterSpec(128, nonce))
        val encrypted = cipher.doFinal(plainBytes)
        return ByteBuffer.allocate(4 + 1 + SALT_SIZE + NONCE_SIZE + encrypted.size)
            .putInt(BACKUP_MAGIC).put(BACKUP_VERSION).put(salt).put(nonce).put(encrypted).array()
    }

    /** Wrong password or a modified backup causes authenticated decryption to fail. */
    fun decryptBackup(fileBytes: ByteArray, password: CharArray): ByteArray {
        require(fileBytes.size > 4 + 1 + SALT_SIZE + NONCE_SIZE + 16) { "Invalid backup file." }
        val input = ByteBuffer.wrap(fileBytes)
        require(input.int == BACKUP_MAGIC) { "Unknown backup format." }
        require(input.get() == BACKUP_VERSION) { "Unsupported backup version." }
        val salt = ByteArray(SALT_SIZE).also { input.get(it) }
        val nonce = ByteArray(NONCE_SIZE).also { input.get(it) }
        val encrypted = ByteArray(input.remaining()).also { input.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derive(password, salt), "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(encrypted)
    }


    /** Streaming variant for large backups; does not load the archive into memory. */
    fun encryptBackup(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        onProgress: (Long) -> Unit = {}
    ) {
        require(validate(String(password)).valid) { validate(String(password)).message }
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(NONCE_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive(password, salt), "AES"), GCMParameterSpec(128, nonce))
        output.write(ByteBuffer.allocate(4 + 1 + SALT_SIZE + NONCE_SIZE)
            .putInt(BACKUP_MAGIC).put(BACKUP_VERSION).put(salt).put(nonce).array())
        CipherOutputStream(output, cipher).use { encrypted ->
            val buffer = ByteArray(128 * 1024)
            var total = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) {
                    throw java.io.InterruptedIOException("عملیات رمزگذاری متوقف شد.")
                }
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                encrypted.write(buffer, 0, count)
                total += count
                onProgress(total)
            }
        }
    }

    /** Streaming authenticated decryption for large backup files. */
    fun decryptBackup(input: InputStream, output: OutputStream, password: CharArray) {
        require(password.size >= MIN_LENGTH) { "Password does not meet the security policy." }
        val header = ByteArray(4 + 1 + SALT_SIZE + NONCE_SIZE)
        var offset = 0
        while (offset < header.size) {
            val read = input.read(header, offset, header.size - offset)
            require(read > 0) { "Invalid backup file." }
            offset += read
        }
        val buffer = ByteBuffer.wrap(header)
        require(buffer.int == BACKUP_MAGIC) { "Unknown backup format." }
        require(buffer.get() == BACKUP_VERSION) { "Unsupported backup version." }
        val salt = ByteArray(SALT_SIZE).also { buffer.get(it) }
        val nonce = ByteArray(NONCE_SIZE).also { buffer.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derive(password, salt), "AES"), GCMParameterSpec(128, nonce))
        CipherInputStream(input, cipher).use { decrypted -> decrypted.copyTo(output, 128 * 1024) }
        output.flush()
    }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
