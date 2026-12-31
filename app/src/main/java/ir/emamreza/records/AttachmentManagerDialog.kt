package ir.emamreza.records

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import ir.emamreza.records.data.AttachmentDao
import ir.emamreza.records.data.AttachmentRecord
import ir.emamreza.records.security.AttachmentFileEncryption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.UUID

@Composable
internal fun AttachmentManagerDialog(
    ownerType: String,
    ownerId: Long,
    dao: AttachmentDao,
    onClose: () -> Unit,
    onExternalActivityStart: () -> Unit = {},
    onExternalActivityFinish: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val attachments by dao.observeForOwner(ownerType, ownerId).collectAsState(initial = emptyList())
    var pendingSingleDownloadId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableLongStateOf(0L) }
    var downloadProgress by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Float?>(null) }
    var downloadProgressText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var downloadBusy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    fun updateProgress(done: Long, total: Long, name: String) {
        downloadProgress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else null
        downloadProgressText = if (total > 0L) "$name - ${(done * 100 / total).coerceIn(0L, 100L)}٪"
            else "$name - ${done / (1024 * 1024)} مگابایت دریافت شده"
    }
    val singleDownloadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { destination ->
        onExternalActivityFinish()
        val item = attachments.firstOrNull { it.id == pendingSingleDownloadId }
        if (destination != null && item != null) scope.launch {
            downloadBusy = true
            downloadProgress = 0f
            downloadProgressText = "آماده‌سازی ${item.displayName}"
            try {
                withContext(Dispatchers.IO) {
                    RecordDownloadManager.saveUri(context, Uri.parse(item.contentUri), destination) { done, total ->
                        scope.launch(Dispatchers.Main) { updateProgress(done, total, item.displayName) }
                    }
                }
                Toast.makeText(context, "فایل «${item.displayName}» ذخیره شد.", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "دانلود فایل ناموفق بود: ${e.message ?: "خطای نامشخص"}", Toast.LENGTH_LONG).show()
            } finally {
                downloadBusy = false
                downloadProgress = null
                downloadProgressText = ""
                pendingSingleDownloadId = 0L
            }
        } else pendingSingleDownloadId = 0L
    }
    val zipExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
        onExternalActivityFinish()
        if (destination != null) scope.launch {
            downloadBusy = true
            downloadProgress = 0f
            downloadProgressText = "آماده‌سازی فایل‌های پیوست"
            try {
                val result = withContext(Dispatchers.IO) {
                    exportAttachmentsZip(context, attachments, destination) { done, total, name ->
                        scope.launch(Dispatchers.Main) { updateProgress(done, total, name) }
                    }
                }
                Toast.makeText(context, "ذخیره گروهی انجام شد: ${result.first} فایل؛ ناموفق: ${result.second}", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, "ساخت فایل ZIP ناموفق بود: ${e.message ?: "خطای نامشخص"}", Toast.LENGTH_LONG).show()
            } finally {
                downloadBusy = false
                downloadProgress = null
                downloadProgressText = ""
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        onExternalActivityFinish()
        if (selected.isNotEmpty()) scope.launch {
            var added = 0
            var failed = 0
            selected.forEach { uri ->
                var stored: String? = null
                try {
                    stored = withContext(Dispatchers.IO) { persistAttachment(context, uri) }
                    if (stored == null) {
                        failed++
                    } else {
                        dao.insert(
                            AttachmentRecord(
                                ownerType = ownerType,
                                ownerId = ownerId,
                                displayName = queryDisplayName(context, uri),
                                mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream",
                                contentUri = stored
                            )
                        )
                        added++
                    }
                } catch (_: Exception) {
                    // Do not leave an orphaned private copy or persisted URI grant when
                    // the attachment row could not be committed to the database.
                    stored?.let { savedUri ->
                        withContext(Dispatchers.IO) {
                            deletePrivateCopy(context, savedUri)
                            try {
                                context.contentResolver.releasePersistableUriPermission(
                                    Uri.parse(savedUri),
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            } catch (_: Exception) { }
                        }
                    }
                    failed++
                }
            }
            if (failed > 0) {
                Toast.makeText(context, "$added فایل افزوده شد؛ $failed فایل قابل ذخیره نبود.", Toast.LENGTH_LONG).show()
            } else if (added > 0) {
                Toast.makeText(context, "$added فایل با موفقیت افزوده شد.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    AlertDialog(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = androidx.compose.ui.graphics.Color(0xFF082D25),
        onDismissRequest = onClose,
        title = { Text("مستندات پرونده", color = androidx.compose.ui.graphics.Color(0xFFFFE6A6)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("فایل‌ها فقط به همین پرونده و همین بخش متصل می‌شوند.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onExternalActivityStart(); picker.launch(arrayOf("*/*")) }) { Text("افزودن فایل") }
                    TextButton(
                        enabled = attachments.isNotEmpty(),
                        onClick = { onExternalActivityStart(); zipExportLauncher.launch("attachments-${ownerType}-${ownerId}.zip") }
                    ) { Text("ذخیره گروهی ZIP") }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(attachments, key = { it.id }) { item ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.displayName)
                                    Text(item.mimeType)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(onClick = { scope.launch { openAttachment(context, item) } }) { Text("بازکردن") }
                                        TextButton(onClick = {
                                            pendingSingleDownloadId = item.id
                                            onExternalActivityStart()
                                            singleDownloadLauncher.launch(item.displayName.ifBlank { "مستند-${item.id}" })
                                        }) { Text("دانلود") }
                                    }
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { deletePrivateCopy(context, item.contentUri) }
                                        dao.delete(item)
                                    }
                                }) { Text("حذف") }
                            }
                        }
                    }
                    if (attachments.isEmpty()) item { Text("هنوز مستندی به این پرونده افزوده نشده است.") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("بستن") } }
    )
    if (downloadBusy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("در حال دانلود مستندات") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(downloadProgressText)
                    if (downloadProgress != null) {
                        LinearProgressIndicator(progress = { downloadProgress!! }, modifier = Modifier.fillMaxWidth())
                        Text("${(downloadProgress!! * 100).toInt()}٪")
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("در حال دریافت داده‌ها…")
                    }
                    Text("لطفاً تا پایان عملیات منتظر بمانید.")
                }
            },
            confirmButton = {}
        )
    }
}

private fun exportAttachmentsZip(
    context: Context,
    items: List<AttachmentRecord>,
    destination: Uri,
    onProgress: (Long, Long, String) -> Unit = { _, _, _ -> }
): Pair<Int, Int> {
    var saved = 0
    var failed = 0
    val totalBytes = items.sumOf { item ->
        try {
            val uri = Uri.parse(item.contentUri)
            if (uri.scheme == "file") File(uri.path ?: "").length().coerceAtLeast(0L)
            else context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) { 0L }
    }
    var completedBytes = 0L
    val output = context.contentResolver.openOutputStream(destination, "w")
        ?: throw IllegalStateException("امکان ایجاد فایل ZIP وجود ندارد.")
    output.use { stream ->
        ZipOutputStream(stream).use { zip ->
            val usedNames = mutableSetOf<String>()
            items.forEachIndexed { index, item ->
                try {
                    val rawName = item.displayName.substringAfterLast('/').substringAfterLast('\\')
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF ]"), "_")
                        .trim().take(100).ifBlank { "attachment-${index + 1}" }
                    var entryName = safeName
                    var suffix = 1
                    while (!usedNames.add(entryName)) {
                        suffix++
                        val dot = safeName.lastIndexOf('.').takeIf { it > 0 } ?: safeName.length
                        entryName = safeName.substring(0, dot) + "-$suffix" + safeName.substring(dot)
                    }
                    val uri = Uri.parse(item.contentUri)
                    val input = AttachmentFileEncryption.openInputStream(context, uri)
                    var entryOpen = false
                    try {
                        zip.putNextEntry(ZipEntry(entryName))
                        entryOpen = true
                        input.use { from ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                val count = from.read(buffer)
                                if (count < 0) break
                                zip.write(buffer, 0, count)
                                completedBytes += count
                                onProgress(completedBytes, totalBytes, item.displayName)
                            }
                        }
                        zip.closeEntry()
                        entryOpen = false
                        saved++
                    } catch (_: Exception) {
                        if (entryOpen) {
                            try { zip.closeEntry() } catch (_: Exception) { }
                        }
                        failed++
                    }
                } catch (_: Exception) {
                    failed++
                }
            }
        }
    }
    return saved to failed
}

private fun persistAttachment(context: Context, source: Uri): String? {
    // Always copy selected documents into app-private encrypted storage. Keeping a
    // persistable external content:// URI would bypass encryption-at-rest and make
    // backup/restore dependent on the original provider and device.
    val directory = File(context.filesDir, "attachments/managed").apply {
        check(exists() || mkdirs()) { "ساخت پوشه پیوست ناموفق بود." }
    }
    val destination = File(directory, UUID.randomUUID().toString())
    return try {
        val input = context.contentResolver.openInputStream(source) ?: return null
        input.use { stream -> AttachmentFileEncryption.encryptFrom(context, stream, destination) }
        Uri.fromFile(destination).toString()
    } catch (_: Exception) {
        destination.delete()
        null
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
    return try {
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: (uri.lastPathSegment ?: "فایل پیوست")
    } catch (_: Exception) {
        uri.lastPathSegment ?: "فایل پیوست"
    }
}

private fun deletePrivateCopy(context: Context, uriText: String) {
    try {
        val uri = Uri.parse(uriText)
        if (uri.scheme == "file") {
            val file = File(uri.path ?: return).canonicalFile
            val roots = listOf("attachments/managed", "attachments/imported").map { File(context.filesDir, it).canonicalFile }
            if (roots.any { root -> file.path.startsWith(root.path + File.separator) }) file.delete()
        } else if (uri.scheme == "content") {
            // Release the persisted Storage Access Framework grant when the attachment is removed.
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    } catch (_: Exception) { }
}

internal object AttachmentManagerStore {
    suspend fun addFromUri(
        context: Context,
        dao: AttachmentDao,
        ownerType: String,
        ownerId: Long,
        uri: Uri
    ): Boolean = withContext(Dispatchers.IO) {
        val stored = persistAttachment(context, uri) ?: return@withContext false
        try {
            dao.insert(
                AttachmentRecord(
                    ownerType = ownerType,
                    ownerId = ownerId,
                    displayName = queryDisplayName(context, uri),
                    mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream",
                    contentUri = stored
                )
            )
            true
        } catch (_: Exception) {
            deletePrivateCopy(context, stored)
            false
        }
    }

    suspend fun deleteForOwner(
        context: Context,
        dao: AttachmentDao,
        ownerType: String,
        ownerId: Long
    ) = withContext(Dispatchers.IO) {
        dao.getForOwner(ownerType, ownerId).forEach { item ->
            deletePrivateCopy(context, item.contentUri)
        }
        dao.deleteForOwner(ownerType, ownerId)
    }
}


internal suspend fun openAttachment(context: Context, item: AttachmentRecord) {
    try {
        val original = Uri.parse(item.contentUri)
        // Temporary-file cleanup and decryption may scan/copy a large video. Keep all
        // file work off the UI thread so opening an attachment cannot freeze the record screen.
        val viewUri = withContext(Dispatchers.IO) {
            AttachmentFileEncryption.cleanupTemporaryFiles(context)
            if (original.scheme == "file") {
                val plaintext = AttachmentFileEncryption.decryptToCache(context, original, originalFileName = item.displayName)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", plaintext)
            } else original
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(viewUri, item.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "بازکردن مستند"))
    } catch (e: Exception) {
        Toast.makeText(context, "بازکردن فایل ممکن نشد: ${e.message ?: "برنامه مناسب نصب نیست"}", Toast.LENGTH_LONG).show()
    }
}
