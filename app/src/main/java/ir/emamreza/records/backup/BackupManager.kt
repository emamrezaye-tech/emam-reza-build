package ir.emamreza.records.backup

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.InterruptedIOException
import android.util.Base64
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import ir.emamreza.records.security.PasswordSecurity
import ir.emamreza.records.security.AttachmentFileEncryption
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater
import java.io.BufferedOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible

enum class BackupScope(val title: String, val tables: List<String>, val ownerType: String?) {
    PEOPLE("اشخاص", listOf("case_records"), "person"),
    FOREIGN("اتباع", listOf("foreign_records"), "foreign"),
    WATCH("دیده‌بان", listOf("observations"), "watch"),
    VIRTUAL_SPACE("فضای مجازی", listOf("virtual_space_records"), "virtual_space"),
    ALL("همه بخش‌ها", listOf("case_records", "foreign_records", "observations", "virtual_space_records"), null)
}

data class BackupResult(val records: Int, val attachments: Int, val missingAttachments: Int)

object BackupManager {
    private const val MANIFEST = "manifest.json"

    suspend fun createBackup(
        context: Context,
        database: RoomDatabase,
        scope: BackupScope,
        destination: Uri,
        password: CharArray,
        onProgress: (String) -> Unit = {}
    ): BackupResult = withContext(Dispatchers.IO) {
        var lastProgressNanos = 0L
        var lastProgressText = ""
        var progressPercent = 0
        fun reportProgress(message: String, force: Boolean = false) {
            val now = System.nanoTime()
            val rendered = "[$progressPercent%] $message"
            val important = force || message.startsWith("در حال باز کردن فایل:") || message.startsWith("ذخیره شد:") || message.startsWith("خواندن فایل") || message.startsWith("پشتیبان‌گیری تکمیل")
            if (rendered != lastProgressText && (important || now - lastProgressNanos >= 350_000_000L)) {
                lastProgressText = rendered
                lastProgressNanos = now
                try { onProgress(rendered) } catch (_: Exception) { /* UI reporting must not abort backup. */ }
            }
        }
        cleanupAbandonedArchives(context)
        reportProgress("آماده‌سازی فایل پشتیبان...")
        val tempZip = File(context.cacheDir, "backup-${UUID.randomUUID()}.zip")
        var recordCount = 0
        var attachmentCount = 0
        var missingCount = 0
        try {
            require(password.size >= PasswordSecurity.MIN_LENGTH) { "رمز پشتیبان‌گیری باید حداقل ۸ نویسه باشد." }
            val sqlDbForCount = database.openHelper.readableDatabase
            val totalWorkRows = (scope.tables.sumOf { countRows(sqlDbForCount, it, null) } +
                countRows(sqlDbForCount, "attachments", scope.ownerType)).coerceAtLeast(1)
            var completedWorkRows = 0
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZip), 256 * 1024)).use { zip ->
                // Photos/videos are already compressed; fastest ZIP mode avoids spending minutes recompressing media. The outer AES-GCM layer still protects the complete archive.
                zip.setLevel(Deflater.BEST_SPEED)
                val tablesJson = JSONObject()
                val sqlDb = database.openHelper.readableDatabase
                val tables = scope.tables + "attachments"
                for (table in tables) {
                    reportProgress(if (table == "attachments") "در حال ذخیره مستندات پرونده‌ها..." else "در حال جمع‌آوری اطلاعات: $table")
                    val rows = JSONArray()
                    val cursor = if (table == "attachments" && scope.ownerType != null) {
                        sqlDb.query("SELECT * FROM attachments WHERE ownerType = ?", arrayOf(scope.ownerType))
                    } else {
                        sqlDb.query("SELECT * FROM $table")
                    }
                    cursor.use { c ->
                        while (c.moveToNext()) {
                            currentCoroutineContext().ensureActive()
                            if ((recordCount + attachmentCount + missingCount) % 5 == 0) reportProgress("در حال پردازش پرونده‌ها و فایل‌ها؛ پرونده‌های پردازش‌شده: $recordCount، فایل‌ها: $attachmentCount")
                            val row = cursorToJson(c)
                            if (table == "attachments") {
                                val uriText = row.optString("contentUri")
                                val entryName = "attachments/${row.optLong("id")}-${UUID.randomUUID()}"
                                val copied = copyUriToZip(context, uriText, zip, entryName) { message -> reportProgress(message) }
                                if (copied) {
                                    row.put("__backupEntry", entryName)
                                    attachmentCount++
                                } else {
                                    missingCount++
                                }
                            } else {
                                recordCount++
                                val copiedAssets = copyRecordUriFieldsToZip(context, table, row, zip) { message -> reportProgress(message) }
                                attachmentCount += copiedAssets.first
                                missingCount += copiedAssets.second
                            }
                            rows.put(row)
                            completedWorkRows++
                            progressPercent = (completedWorkRows * 80 / totalWorkRows).coerceIn(0, 80)
                            reportProgress(
                                "پرونده‌های پردازش‌شده: $recordCount، پیوست‌های پردازش‌شده: $attachmentCount؛ " +
                                    "$completedWorkRows از $totalWorkRows ردیف",
                                true
                            )
                        }
                    }
                    tablesJson.put(table, rows)
                }
                if (missingCount > 0) {
                    throw IllegalStateException("پشتیبان‌گیری کامل نشد: $missingCount پیوست قابل خواندن نبود. فایل ناقص ذخیره نشد؛ دسترسی فایل‌ها را بررسی و دوباره تلاش کنید.")
                }
                val manifest = JSONObject()
                    .put("format", "emamreza-backup")
                    .put("version", 1)
                    .put("scope", scope.name)
                    .put("createdAt", System.currentTimeMillis())
                    .put("tables", tablesJson)
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            progressPercent = 80
            reportProgress("اطلاعات جمع‌آوری شد؛ در حال رمزگذاری امن فایل پشتیبان...", true)
            val tempEncrypted = File(context.cacheDir, "backup-${UUID.randomUUID()}.erbackup")
            try {
                FileInputStream(tempZip).use { input ->
                    FileOutputStream(tempEncrypted).use { encryptedOut ->
                        PasswordSecurity.encryptBackup(input, encryptedOut, password) { encryptedBytes ->
                            val totalBytes = tempZip.length().coerceAtLeast(1L)
                            progressPercent = (80 + (encryptedBytes * 20 / totalBytes).toInt()).coerceIn(80, 99)
                            reportProgress("رمزگذاری: ${formatBytes(encryptedBytes)} از ${formatBytes(totalBytes)}")
                        }
                    }
                }
                // Do not touch the selected SAF document until the authenticated archive is complete.
                try {
                    runInterruptible(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(destination, "w")
                            ?: throw IllegalStateException("امکان نوشتن فایل پشتیبان وجود ندارد.")
                        output.use { out ->
                            FileInputStream(tempEncrypted).use { input ->
                                val buffer = ByteArray(128 * 1024)
                                var copied = 0L
                                while (true) {
                                    if (Thread.currentThread().isInterrupted) {
                                        throw InterruptedIOException("ذخیره فایل پشتیبان متوقف شد.")
                                    }
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    out.write(buffer, 0, count)
                                    copied += count
                                    reportProgress("در حال ذخیره فایل رمزگذاری‌شده: ${formatBytes(copied)}")
                                }
                                out.flush()
                            }
                        }
                    }
                } catch (failure: Throwable) {
                    deleteCreatedDocument(context, destination)
                    throw failure
                }
            } finally {
                tempEncrypted.delete()
            }
            progressPercent = 100
            reportProgress("پشتیبان‌گیری تکمیل شد.", true)
            BackupResult(recordCount, attachmentCount, missingCount)
        } finally {
            tempZip.delete()
            password.fill('\u0000')
        }
    }

    suspend fun restoreBackup(
        context: Context,
        database: RoomDatabase,
        source: Uri,
        password: CharArray,
        onProgress: (String) -> Unit = {}
    ): BackupResult = withContext(Dispatchers.IO) {
        var progressPercent = 0
        fun reportProgress(message: String) {
            try { onProgress("[$progressPercent%] $message") } catch (_: Exception) { /* UI reporting must not abort restore. */ }
        }
        cleanupAbandonedArchives(context)
        reportProgress("آماده‌سازی برای بازیابی...")
        val tempZip = File(context.cacheDir, "restore-${UUID.randomUUID()}.zip")
        var recordCount = 0
        var attachmentCount = 0
        var missingCount = 0
        try {
            require(password.size >= PasswordSecurity.MIN_LENGTH) { "رمز پشتیبان‌گیری باید حداقل ۸ نویسه باشد." }
            reportProgress("در حال رمزگشایی و بررسی صحت فایل...")
            runInterruptible(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(source)
                    ?: throw IllegalStateException("خواندن فایل پشتیبان ممکن نیست.")
                input.use { encrypted ->
                    FileOutputStream(tempZip).use { plain ->
                        PasswordSecurity.decryptBackup(encrypted, plain, password)
                    }
                }
            }
            progressPercent = 15
            reportProgress("رمزگشایی و بررسی رمز فایل موفق بود.")
            ZipFile(tempZip).use { zip ->
                val manifestEntry = zip.getEntry(MANIFEST) ?: throw IllegalArgumentException("فایل پشتیبان معتبر نیست.")
                val manifest = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
                require(manifest.optString("format") == "emamreza-backup") { "فرمت پشتیبان شناخته‌شده نیست." }
                require(manifest.optInt("version") == 1) { "نسخه فایل پشتیبان پشتیبانی نمی‌شود." }
                val tables = manifest.getJSONObject("tables")
                val selectedTables = listOf("case_records", "foreign_records", "observations", "virtual_space_records")
                    .filter { tables.has(it) } + if (tables.has("attachments")) listOf("attachments") else emptyList()
                val totalRestoreRows = selectedTables.sumOf { tables.getJSONArray(it).length() }.coerceAtLeast(1)
                var completedRestoreRows = 0
                val sqlDb = database.openHelper.writableDatabase
                val idMap = mutableMapOf<String, Long>()
                val restoredAttachmentFiles = File(context.filesDir, "attachments/imported").apply { mkdirs() }
                // Files are written before their database rows commit. Track them so a failed
                // restore transaction cannot leave orphaned private files behind.
                val createdFiles = mutableListOf<File>()
                sqlDb.beginTransaction()
                try {
                    for (table in selectedTables.filter { it != "attachments" }) {
                        val rows = tables.getJSONArray(table)
                        for (i in 0 until rows.length()) {
                            currentCoroutineContext().ensureActive()
                            val row = rows.getJSONObject(i)
                            val oldId = row.optLong("id")
                            val restoredUris = restoreRecordUriFields(context, zip, row, restoredAttachmentFiles, createdFiles) { message -> reportProgress(message) }
                            attachmentCount += restoredUris.first
                            missingCount += restoredUris.second
                            val values = jsonToValues(row, omit = setOf("id", "__backupEntry", "__uriEntries"))
                            val newId = sqlDb.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
                            if (oldId > 0 && newId > 0) idMap["$table:$oldId"] = newId
                            recordCount++
                            completedRestoreRows++
                            progressPercent = (15 + completedRestoreRows * 85 / totalRestoreRows).coerceIn(15, 99)
                            reportProgress(
                                "پرونده‌های بازیابی‌شده: $recordCount، پیوست‌های بازیابی‌شده: $attachmentCount؛ " +
                                    "$completedRestoreRows از $totalRestoreRows ردیف"
                            )
                        }
                    }
                    if (tables.has("attachments")) {
                        val rows = tables.getJSONArray("attachments")
                        for (i in 0 until rows.length()) {
                            currentCoroutineContext().ensureActive()
                            val row = rows.getJSONObject(i)
                            val ownerType = row.optString("ownerType")
                            val ownerTable = tableForOwner(ownerType)
                            val oldOwnerId = row.optLong("ownerId")
                            val newOwnerId = ownerTable?.let { idMap["$it:$oldOwnerId"] }
                            // Skip attachments whose owner record was not restored. This prevents
                            // binding a backup file to an unrelated record with the same local ID.
                            if (newOwnerId == null) {
                                missingCount++
                                continue
                            }
                            var contentUri = row.optString("contentUri")
                            val backupEntry = row.optString("__backupEntry")
                            if (backupEntry.isNotBlank()) {
                                val entry = zip.getEntry(backupEntry)
                                if (entry != null) {
                                    val safeName = row.optString("displayName").replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "attachment" }
                                    val file = File(restoredAttachmentFiles, "${UUID.randomUUID()}-$safeName")
                                    zip.getInputStream(entry).use { src ->
                                        // Keep the database transaction on its owning IO thread while
                                        // staging media. Switching Dispatchers inside the transaction
                                        // can move SQLite work to another thread and break transaction scope.
                                        runInterruptible {
                                            AttachmentFileEncryption.encryptFrom(context, src, file) { bytes ->
                                                reportProgress("در حال رمزگذاری پیوست بازیابی‌شده: ${formatBytes(bytes)}")
                                            }
                                        }
                                    }
                                    createdFiles.add(file)
                                    contentUri = Uri.fromFile(file).toString()
                                    attachmentCount++
                                } else {
                                    missingCount++
                                }
                            } else {
                                // Never keep a URI that points to the source device after a failed restore.
                                contentUri = ""
                                missingCount++
                            }
                            val values = jsonToValues(row, omit = setOf("id", "__backupEntry", "ownerId", "contentUri"))
                            values.put("ownerId", newOwnerId)
                            values.put("contentUri", contentUri)
                            sqlDb.insert("attachments", SQLiteDatabase.CONFLICT_ABORT, values)
                            completedRestoreRows++
                            progressPercent = (15 + completedRestoreRows * 85 / totalRestoreRows).coerceIn(15, 99)
                            reportProgress(
                                "پرونده‌های بازیابی‌شده: $recordCount، پیوست‌های بازیابی‌شده: $attachmentCount؛ " +
                                    "$completedRestoreRows از $totalRestoreRows ردیف"
                            )
                        }
                    }
                    // Never commit a partial restore. Missing record media, attachment
                    // entries, or owner mappings invalidate the whole import.
                    if (missingCount > 0) {
                        throw IllegalStateException(
                            "بازیابی کامل نشد: $missingCount پیوست یا ارتباط پرونده پیدا نشد. " +
                                "هیچ‌یک از اطلاعات این نوبت ثبت نشد؛ فایل پشتیبان را بررسی کنید."
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    sqlDb.setTransactionSuccessful()
                } catch (failure: Throwable) {
                    // Roll back files as well as rows if any insert or restore step fails.
                    createdFiles.forEach { it.delete() }
                    throw failure
                } finally {
                    sqlDb.endTransaction()
                }
            }
            progressPercent = 100
            reportProgress("بازیابی و ادغام اطلاعات تکمیل شد.")
            BackupResult(recordCount, attachmentCount, missingCount)
        } finally {
            tempZip.delete()
            password.fill('\u0000')
        }
    }

    /** Remove abandoned plaintext ZIP staging files left by a process killed mid-backup/restore. */
    private fun cleanupAbandonedArchives(context: Context) {
        val cutoff = System.currentTimeMillis() - 12L * 60 * 60 * 1000
        context.cacheDir.listFiles()?.forEach { file ->
            if ((file.name.startsWith("backup-") || file.name.startsWith("restore-")) &&
                (file.name.endsWith(".zip") || file.name.endsWith(".erbackup")) &&
                file.lastModified() < cutoff
            ) {
                file.delete()
            }
        }
    }

    private fun countRows(db: SupportSQLiteDatabase, table: String, ownerType: String?): Int {
        val cursor = if (table == "attachments" && ownerType != null) {
            db.query("SELECT COUNT(*) FROM attachments WHERE ownerType = ?", arrayOf(ownerType))
        } else {
            db.query("SELECT COUNT(*) FROM $table")
        }
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    private fun deleteCreatedDocument(context: Context, uri: Uri) {
        try {
            when {
                uri.scheme == "file" -> File(uri.path.orEmpty()).delete()
                android.provider.DocumentsContract.isDocumentUri(context, uri) ->
                    android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
                else -> context.contentResolver.delete(uri, null, null)
            }
        } catch (_: Exception) {
            // Some SAF providers do not support deletion.
        }
    }

    private fun cursorToJson(cursor: Cursor): JSONObject {
        val row = JSONObject()
        for (i in 0 until cursor.columnCount) {
            val name = cursor.getColumnName(i)
            when (cursor.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> row.put(name, JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> row.put(name, cursor.getDouble(i))
                Cursor.FIELD_TYPE_BLOB -> row.put(name, JSONObject().put("__blob", Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP)))
                else -> row.put(name, cursor.getString(i))
            }
        }
        return row
    }

    private fun jsonToValues(row: JSONObject, omit: Set<String>): ContentValues {
        val values = ContentValues()
        val keys = row.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in omit) continue
            val value = row.opt(key)
            when {
                value == null || value === JSONObject.NULL -> values.putNull(key)
                value is JSONObject && value.has("__blob") -> values.put(key, Base64.decode(value.getString("__blob"), Base64.NO_WRAP))
                value is Boolean -> values.put(key, if (value) 1 else 0)
                value is Int -> values.put(key, value)
                value is Long -> values.put(key, value)
                value is Double -> values.put(key, value)
                else -> values.put(key, value.toString())
            }
        }
        return values
    }

    /**
     * Copies one attachment in bounded chunks and reports byte-level progress.
     * A slow video therefore keeps updating the UI instead of looking frozen.
     */
    private suspend fun copyUriToZip(
        context: Context,
        uriText: String,
        zip: ZipOutputStream,
        entryName: String,
        onProgress: (String) -> Unit = {}
    ): Boolean {
        if (uriText.isBlank()) return false
        val uri = Uri.parse(uriText)
        var label = "پیوست"
        return try {
            label = if (uri.scheme == "file") File(uri.path.orEmpty()).name.ifBlank { "پیوست" }
                else uri.lastPathSegment?.takeLast(48)?.ifBlank { "پیوست" } ?: "پیوست"
            onProgress("در حال باز کردن فایل: $label")
            runInterruptible(Dispatchers.IO) {
                AttachmentFileEncryption.openInputStream(context, uri, migrateLegacy = false).use { input ->
                    onProgress("فایل باز شد؛ در حال خواندن $label...")
                    zip.putNextEntry(ZipEntry(entryName))
                    try {
                        val buffer = ByteArray(128 * 1024)
                        var copied = 0L
                        var lastReported = 0L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("عملیات پشتیبان‌گیری متوقف شد.")
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            zip.write(buffer, 0, count)
                            copied += count
                            if (copied - lastReported >= 1024L * 1024L) {
                                onProgress("در حال ذخیره $label — ${formatBytes(copied)}")
                                lastReported = copied
                            }
                        }
                        onProgress("ذخیره شد: $label — ${formatBytes(copied)}")
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (cancelled: InterruptedIOException) {
            throw cancelled
        } catch (failure: Exception) {
            onProgress("خواندن فایل «$label» ناموفق بود: ${failure.message ?: "خطای دسترسی یا فایل ناقص"}")
            throw IllegalStateException("خواندن پیوست «$label» ناموفق بود؛ بکاپ ناقص ساخته نشد.", failure)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes بایت"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
        return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
    }

    private suspend fun copyRecordUriFieldsToZip(
        context: Context,
        table: String,
        row: JSONObject,
        zip: ZipOutputStream,
        onProgress: (String) -> Unit = {}
    ): Pair<Int, Int> {
        val mappings = JSONObject()
        var copiedCount = 0
        var missingCount = 0
        val keys = row.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!(key.endsWith("Uri") || key == "mediaUris")) continue
            val raw = row.optString(key)
            if (raw.isBlank() || raw == "null") continue
            val values = if (key == "mediaUris") raw.split("|").filter { it.isNotBlank() } else listOf(raw)
            val entries = JSONArray()
            for ((index, value) in values.withIndex()) {
                currentCoroutineContext().ensureActive()
                val entryName = "record-assets/$table/${row.optLong("id")}/$key/$index-${UUID.randomUUID()}"
                if (copyUriToZip(context, value, zip, entryName, onProgress)) {
                    entries.put(entryName)
                    copiedCount++
                } else {
                    entries.put(JSONObject.NULL)
                    missingCount++
                }
            }
            if (key == "mediaUris") mappings.put(key, entries)
            else if (entries.length() > 0) mappings.put(key, entries.opt(0))
        }
        if (mappings.length() > 0) row.put("__uriEntries", mappings)
        return copiedCount to missingCount
    }

    private suspend fun restoreRecordUriFields(
        context: Context,
        zip: ZipFile,
        row: JSONObject,
        destination: File,
        createdFiles: MutableList<File>,
        onProgress: (String) -> Unit
    ): Pair<Int, Int> {
        val mappings = row.optJSONObject("__uriEntries") ?: return 0 to 0
        var restored = 0
        var missing = 0
        val keys = mappings.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val mapped = mappings.opt(key)
            if (mapped is JSONArray) {
                val values = mutableListOf<String>()
                for (i in 0 until mapped.length()) {
                    val entryName = mapped.optString(i)
                    val fileUri = restoreZipEntry(context, zip, entryName, destination, createdFiles, onProgress)
                    if (fileUri != null) {
                        values.add(fileUri)
                        restored++
                    } else {
                        values.add("")
                        missing++
                    }
                }
                row.put(key, values.filter { it.isNotBlank() }.joinToString("|"))
            } else {
                val fileUri = restoreZipEntry(context, zip, mapped?.toString().orEmpty(), destination, createdFiles, onProgress)
                if (fileUri != null) {
                    row.put(key, fileUri)
                    restored++
                } else {
                    row.put(key, "")
                    missing++
                }
            }
        }
        return restored to missing
    }

    private suspend fun restoreZipEntry(
        context: Context,
        zip: ZipFile,
        entryName: String,
        destination: File,
        createdFiles: MutableList<File>,
        onProgress: (String) -> Unit
    ): String? {
        if (entryName.isBlank()) return null
        val entry = zip.getEntry(entryName) ?: return null
        val file = File(destination, "${UUID.randomUUID()}-asset")
        return try {
            onProgress("در حال بازیابی پیوست: ${entryName.substringAfterLast('/').take(36)}")
            zip.getInputStream(entry).use { src ->
                // This helper is called while the restore transaction is active. The outer
                // restore already runs on Dispatchers.IO; do not dispatch the transaction's
                // file staging to a different IO worker thread.
                runInterruptible {
                    AttachmentFileEncryption.encryptFrom(context, src, file) { bytes ->
                        onProgress("در حال بازیابی پیوست: ${formatBytes(bytes)}")
                    }
                }
            }
            createdFiles.add(file)
            Uri.fromFile(file).toString()
        } catch (cancelled: CancellationException) {
            file.delete()
            throw cancelled
        } catch (failure: Exception) {
            file.delete()
            if (Thread.currentThread().isInterrupted) throw failure
            null
        }
    }

    private fun tableForOwner(ownerType: String): String? = when (ownerType) {
        "person" -> "case_records"
        "foreign" -> "foreign_records"
        "watch" -> "observations"
        "virtual_space" -> "virtual_space_records"
        else -> null
    }
}
