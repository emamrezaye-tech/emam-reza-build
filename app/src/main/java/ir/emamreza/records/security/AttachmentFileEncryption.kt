package ir.emamreza.records.security

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts app-private attachment files independently with an Android Keystore AES-GCM key.
 * The file format is: 4-byte magic, 1-byte version, 12-byte nonce, ciphertext and GCM tag.
 */
internal object AttachmentFileEncryption {
    private val MAGIC = byteArrayOf(0x45, 0x52, 0x41, 0x46) // ERAF
    private const val VERSION = 1
    private const val NONCE_SIZE = 12
    private const val TAG_BITS = 128
    private const val KEY_ALIAS = "emamreza_attachment_files_v1"

    @Synchronized
    private fun key(context: Context, keyAlias: String = KEY_ALIAS, scopeRoot: File? = null): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val rootsToCheck = scopeRoot?.let { listOf(it.canonicalFile) } ?: privateRoots(context)
        val encryptedFilesExist = rootsToCheck.any { root -> root.listFiles()?.any { it.isFile && isEncrypted(it) } == true }
        check(!encryptedFilesExist) { "کلید امن پیوست‌ها در دسترس نیست؛ عملیات برای حفظ فایل‌ها متوقف شد." }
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

    private fun privateRoots(context: Context): List<File> = listOf(
        File(context.filesDir, "attachments/managed").canonicalFile,
        File(context.filesDir, "attachments/imported").canonicalFile,
        File(context.filesDir, "attachments/test-only").canonicalFile
    )

    private fun isPrivateAttachment(context: Context, file: File): Boolean {
        val canonical = try { file.canonicalFile } catch (_: Exception) { return false }
        return privateRoots(context).any { root ->
            canonical.path.startsWith(root.path + File.separator)
        }
    }

    private fun isEncrypted(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC.size) return false
        val header = ByteArray(MAGIC.size)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) return false
                offset += count
            }
        }
        return header.contentEquals(MAGIC)
    }

    /** Encrypts an input stream into a new private file, replacing an existing file safely. */
    fun encryptFrom(
        context: Context,
        input: InputStream,
        destination: File,
        keyAlias: String = KEY_ALIAS,
        onProgress: (Long) -> Unit = {}
    ) {
        val parent = checkNotNull(destination.parentFile)
        check(parent.exists() || parent.mkdirs()) { "ساخت پوشه پیوست ناموفق بود." }
        check(isPrivateAttachment(context, destination)) { "مسیر ذخیره پیوست خارج از فضای خصوصی برنامه است." }
        val temp = File.createTempFile("attachment-encrypted-", ".tmp", parent)
        val backup = File(parent, ".${destination.name}.${System.nanoTime()}.bak")
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(context, keyAlias, parent))
            FileOutputStream(temp).use { raw ->
                raw.write(MAGIC)
                raw.write(VERSION)
                raw.write(cipher.iv)
                CipherOutputStream(raw, cipher).use { encrypted ->
                    val buffer = ByteArray(128 * 1024)
                    var copied = 0L
                    var lastReported = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw java.io.InterruptedIOException("عملیات بازیابی متوقف شد.")
                        }
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        encrypted.write(buffer, 0, count)
                        copied += count
                        if (copied - lastReported >= 1024L * 1024L) {
                            onProgress(copied)
                            lastReported = copied
                        }
                    }
                    onProgress(copied)
                }
            }
            FileInputStream(temp).use { /* ensure the completed file can be opened */ }
            if (destination.exists()) {
                check(destination.renameTo(backup)) { "نسخه قبلی پیوست قابل نگهداری موقت نیست." }
            }
            if (!temp.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                throw IllegalStateException("ذخیره امن پیوست ناموفق بود.")
            }
            backup.delete()
        } catch (failure: Throwable) {
            temp.delete()
            if (backup.exists() && !destination.exists()) backup.renameTo(destination)
            throw failure
        }
    }

    /** Returns a stream of plaintext bytes; private legacy files are encrypted before being read. */
    fun openInputStream(context: Context, uri: Uri, keyAlias: String = KEY_ALIAS, migrateLegacy: Boolean = true): InputStream {
        if (uri.scheme != "file") {
            return context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("خواندن فایل پیوست ممکن نیست.")
        }
        val file = File(uri.path ?: throw IllegalArgumentException("مسیر فایل پیوست معتبر نیست.")).canonicalFile
        if (!isPrivateAttachment(context, file)) {
            return FileInputStream(file)
        }
        check(file.isFile) { "فایل پیوست پیدا نشد." }
        if (!isEncrypted(file)) {
            // Backups must read legacy files without doing a hidden full-file migration first.
            // This avoids appearing frozen at "opening file" for large videos and never mutates
            // the source attachment during backup.
            if (!migrateLegacy) return FileInputStream(file)
            // Migrate old app-private plaintext attachments atomically on first access.
            val tempSource = FileInputStream(file)
            try {
                encryptFrom(context, tempSource, file, keyAlias)
            } finally {
                tempSource.close()
            }
        }
        val raw = FileInputStream(file)
        try {
            val header = ByteArray(MAGIC.size + 1 + NONCE_SIZE)
            var offset = 0
            while (offset < header.size) {
                val count = raw.read(header, offset, header.size - offset)
                if (count < 0) throw IllegalArgumentException("ساختار فایل پیوست رمزگذاری‌شده ناقص است.")
                offset += count
            }
            require(header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "ساختار فایل پیوست معتبر نیست." }
            require(header[MAGIC.size].toInt() == VERSION) { "نسخه رمزگذاری فایل پیوست پشتیبانی نمی‌شود." }
            val nonce = header.copyOfRange(MAGIC.size + 1, header.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(context, keyAlias, file.parentFile), GCMParameterSpec(TAG_BITS, nonce))
            return CipherInputStream(raw, cipher)
        } catch (failure: Throwable) {
            raw.close()
            throw failure
        }
    }

    /** Produces a short-lived plaintext cache copy for external viewers; caller must delete it. */
    fun decryptToCache(
        context: Context,
        uri: Uri,
        keyAlias: String = KEY_ALIAS,
        originalFileName: String = ""
    ): File {
        val directory = File(context.cacheDir, "attachments-open").apply {
            check(exists() || mkdirs()) { "ساخت پوشه موقت بازکردن پیوست ناموفق بود." }
        }
        // Several Android media players inspect the filename extension in addition
        // to the MIME type. Keep the original extension on the decrypted cache file.
        val extension = originalFileName.substringAfterLast('.', "")
            .takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) }
            ?.let { ".$it" } ?: ".tmp"
        val output = File.createTempFile("opened-", extension, directory)
        try {
            openInputStream(context, uri, keyAlias).use { input ->
                FileOutputStream(output).use { target -> input.copyTo(target) }
            }
            return output
        } catch (failure: Throwable) {
            output.delete()
            throw failure
        }
    }

    fun cleanupTemporaryFiles(context: Context) {
        val cutoff = System.currentTimeMillis() - 6L * 60 * 60 * 1000
        File(context.cacheDir, "attachments-open").listFiles()?.forEach {
            if (it.isFile && it.lastModified() < cutoff) it.delete()
        }
    }
}
