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
    fun saveUri(context: Context, source: Uri, destination: Uri) {
        val input = AttachmentFileEncryption.openInputStream(context, source)
        val output = context.contentResolver.openOutputStream(destination, "w")
            ?: throw IllegalStateException("امکان ایجاد فایل مقصد وجود ندارد.")
        input.use { from -> output.use { to -> from.copyTo(to) } }
    }

    suspend fun exportSelectedRecordsZip(
        context: Context,
        dao: AttachmentDao,
        records: List<RecordDownloadItem>,
        destination: Uri,
        ownerType: String
    ): Pair<Int, Int> {
        var saved = 0
        var failed = 0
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
                                input.copyTo(zip)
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

                    val attachments = try { dao.getForOwner(ownerType, record.id) } catch (_: Exception) {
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
