package ir.emamreza.records

import android.content.Context
import android.net.Uri
import ir.emamreza.records.data.AttachmentDao
import ir.emamreza.records.security.AttachmentFileEncryption
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class RecordDownloadItem(
    val id: Long,
    val title: String,
    val facePhotoUri: String = ""
)

internal object RecordDownloadManager {
    fun saveUri(
        context: Context,
        source: Uri,
        destination: Uri,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        val total = sourceLength(context, source)
        val input = AttachmentFileEncryption.openInputStream(context, source)
        val output = context.contentResolver.openOutputStream(destination, "w")
            ?: throw IllegalStateException("امکان ایجاد فایل مقصد وجود ندارد.")
        var copied = 0L
        input.use { from -> output.use { to ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = from.read(buffer)
                if (count < 0) break
                to.write(buffer, 0, count)
                copied += count
                onProgress(copied, total)
            }
            to.flush()
        } }
        check(copied > 0L) { "فایل خالی بود یا داده‌ای برای دانلود دریافت نشد." }
        if (total > 0L) check(copied == total) { "دانلود کامل نشد: $copied از $total بایت دریافت شد." }
    }

    private fun sourceLength(context: Context, uri: Uri): Long {
        return try {
            if (uri.scheme == "file") {
                val path = uri.path ?: return -1L
                val file = java.io.File(path)
                val rawLength = file.length()
                val header = ByteArray(4)
                val encrypted = try {
                    java.io.FileInputStream(file).use { it.read(header) == 4 } &&
                        header.contentEquals(byteArrayOf(0x45, 0x52, 0x41, 0x46))
                } catch (_: Exception) { false }
                if (encrypted && rawLength >= 33L) rawLength - 33L else rawLength
            } else context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) { -1L }
    }

    suspend fun exportSelectedRecordsZip(
        context: Context,
        dao: AttachmentDao,
        records: List<RecordDownloadItem>,
        destination: Uri,
        ownerType: String,
        onProgress: (Long, Long, String) -> Unit = { _, _, _ -> }
    ): Pair<Int, Int> {
        var saved = 0
        var failed = 0
        val attachmentMap = records.associate { it.id to dao.getForOwner(ownerType, it.id) }
        val sources = buildList {
            records.forEach { if (it.facePhotoUri.isNotBlank()) add(Uri.parse(it.facePhotoUri)) }
            attachmentMap.values.flatten().forEach { add(Uri.parse(it.contentUri)) }
        }
        val totalBytes = sources.sumOf { sourceLength(context, it).coerceAtLeast(0L) }
        var completedBytes = 0L
        val output = context.contentResolver.openOutputStream(destination, "w")
            ?: throw IllegalStateException("امکان ایجاد فایل ZIP وجود ندارد.")
        output.use { stream ->
            ZipOutputStream(stream).use { zip ->
                records.forEach { record ->
                    val folder = safeSegment(record.title).ifBlank { "پرونده" } + "-${record.id}"
                    val used = mutableSetOf<String>()
                    fun addFile(name: String, open: () -> InputStream) {
                        var entry = safeSegment(name).ifBlank { "فایل" }
                        val original = entry
                        var suffix = 1
                        while (!used.add(entry)) {
                            suffix++
                            val dot = original.lastIndexOf('.').takeIf { it > 0 } ?: original.length
                            entry = original.substring(0, dot) + "-$suffix" + original.substring(dot)
                        }
                        try {
                            open().use { input ->
                                zip.putNextEntry(ZipEntry("$folder/$entry"))
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    zip.write(buffer, 0, count)
                                    completedBytes += count
                                    onProgress(completedBytes, totalBytes, name)
                                }
                                zip.closeEntry()
                            }
                            saved++
                        } catch (_: Exception) {
                            try { zip.closeEntry() } catch (_: Exception) { }
                            failed++
                        }
                    }

                    if (record.facePhotoUri.isNotBlank()) {
                        try {
                            val faceUri = Uri.parse(record.facePhotoUri)
                            val extension = context.contentResolver.getType(faceUri)
                                ?.substringAfter('/')?.substringBefore(';')
                                ?.let { if (it == "jpeg") "jpg" else it }
                                ?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,5}")) } ?: "jpg"
                            addFile("عکس-چهره.$extension") {
                                AttachmentFileEncryption.openInputStream(context, faceUri)
                            }
                        } catch (_: Exception) {
                            failed++
                        }
                    }

                    val attachments = try { attachmentMap[record.id].orEmpty() } catch (_: Exception) {
                        failed++
                        emptyList()
                    }
                    attachments.forEachIndexed { index, item ->
                        addFile(item.displayName.ifBlank { "مستند-${index + 1}" }) {
                            AttachmentFileEncryption.openInputStream(context, Uri.parse(item.contentUri))
                        }
                    }
                }
            }
        }
        return saved to failed
    }

    private fun safeSegment(value: String): String = value
        .substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF ]"), "_")
        .trim().take(90)
}
