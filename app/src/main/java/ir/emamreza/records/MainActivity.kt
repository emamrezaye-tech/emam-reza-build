package ir.emamreza.records

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import ir.emamreza.records.security.AttachmentFileEncryption
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import ir.emamreza.records.backup.BackupManager
import ir.emamreza.records.backup.BackupScope
import ir.emamreza.records.export.ExportManager
import ir.emamreza.records.security.PasswordSecurity
import ir.emamreza.records.security.OfflineLicenseSecurity
import ir.emamreza.records.license.LicenseIssuerFactory
import ir.emamreza.records.license.AdminLicenseDialog
import ir.emamreza.records.license.UserActivationDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import ir.emamreza.records.data.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


private fun recordFieldValue(record: Any, fieldName: String): String {
    if (fieldName == "*") return record.toString()
    return try {
        val field = record.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(record)?.toString().orEmpty()
    } catch (_: Exception) { "" }
}

private enum class Page(val label: String) { PEOPLE("اشخاص"), FOREIGN("اتباع"), WATCH("دیده‌بان"), VIRTUAL_SPACE("فضای مجازی") }

class MainActivity : FragmentActivity() {
    companion object { private const val SESSION_RESTORE_KEY = "session_restore_after_picker" }
    private fun requestBiometricUnlock(onSuccess: () -> Unit) {
        if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) return
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
        })
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("ورود امن به سامانه امام رضا (ع)")
            .setSubtitle("برای ورود، اثر انگشت خود را تأیید کنید.")
            .setNegativeButtonText("استفاده از رمز ورود")
            .build()
        prompt.authenticate(promptInfo)
    }
    private var resetAppLock: (() -> Unit)? = null
    // SAF pickers temporarily cover this Activity; that is not an app exit.
    private var externalPickerInProgress = false
    private var restoreSessionAfterPicker = false

    override fun onStop() {
        super.onStop()
        // Keep the authenticated session while the user switches apps.
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Preserve the unlock only when Android is recreating the Activity for an
        // external SAF picker. Ordinary recreation must return to the lock screen.
        outState.putBoolean(SESSION_RESTORE_KEY, externalPickerInProgress && restoreSessionAfterPicker)
        super.onSaveInstanceState(outState)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreSessionAfterPicker = savedInstanceState?.getBoolean(SESSION_RESTORE_KEY, false) ?: false
        val licenseIssuer = LicenseIssuerFactory.create(this)
        setContent {
            EmamTheme {
                var database by remember { mutableStateOf<AppDatabase?>(null) }
                var databaseError by remember { mutableStateOf<String?>(null) }
                var databaseLoading by remember { mutableStateOf(true) }
                var databaseAttempt by remember { mutableStateOf(0) }
                LaunchedEffect(databaseAttempt) {
                    databaseLoading = true
                    databaseError = null
                    try {
                        database = withContext(Dispatchers.IO) {
                            AppDatabase.get(this@MainActivity)
                        }
                    } catch (failure: Exception) {
                        databaseError = failure.message ?: "آماده‌سازی پایگاه داده امن ناموفق بود."
                    } finally {
                        databaseLoading = false
                    }
                }
                if (database == null) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                    ) {
                        if (databaseLoading) CircularProgressIndicator()
                        Text(
                            if (databaseLoading) "در حال آماده‌سازی پایگاه داده امن..." 
                            else "پایگاه داده امن باز نشد."
                        )
                        databaseError?.let { Text(it) }
                        if (!databaseLoading) {
                            TextButton(onClick = { databaseAttempt++ }) { Text("تلاش مجدد") }
                        }
                    }
                } else {
                val db = checkNotNull(database)
                var appUnlocked by remember { mutableStateOf(restoreSessionAfterPicker) }
                DisposableEffect(Unit) {
                    resetAppLock = { appUnlocked = false; restoreSessionAfterPicker = false }
                    onDispose { resetAppLock = null }
                }
                if (!appUnlocked) {
                    AppLockScreen(onUnlocked = { appUnlocked = true; restoreSessionAfterPicker = true }, onBiometric = { requestBiometricUnlock { appUnlocked = true; restoreSessionAfterPicker = true } })
                } else {
                var showMainMenu by remember { mutableStateOf(false) }
                var showBackupSettings by remember { mutableStateOf(false) }
                var showAboutDialog by remember { mutableStateOf(false) }
                var showChangePassword by remember { mutableStateOf(false) }
                var showBiometricSettings by remember { mutableStateOf(false) }
                var showLicenseDialog by remember { mutableStateOf(false) }
                var licenseActive by remember { mutableStateOf(OfflineLicenseSecurity.isActive(this@MainActivity)) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(30_000)
                        licenseActive = OfflineLicenseSecurity.isActive(this@MainActivity)
                    }
                }
                val people by db.caseDao().observeAll().collectAsState(initial = emptyList())
                val foreigners by db.foreignRecordDao().observeAll().collectAsState(initial = emptyList())
                val watches by db.observationDao().observeAll().collectAsState(initial = emptyList())
                val virtualRecords by db.virtualSpaceDao().observeAll().collectAsState(initial = emptyList())
                var page by remember { mutableStateOf(Page.PEOPLE) }
                var dashboard by remember { mutableStateOf(true) }
                var search by remember { mutableStateOf("") }
                var filterField by remember { mutableStateOf("*") }
                var filterValue by remember { mutableStateOf("") }
                var filterMenu by remember { mutableStateOf(false) }
                var sortMode by remember { mutableStateOf("newest") }
                var sortMenu by remember { mutableStateOf(false) }
                LaunchedEffect(page) { filterField = "*"; filterValue = ""; sortMode = "newest" }
                var form by remember { mutableStateOf(false) }
                var saveResetKey by remember { mutableIntStateOf(0) }
                var analytics by remember { mutableStateOf(false) }
                var analyticsSectionDialog by remember { mutableStateOf(false) }
                var duplicate by remember { mutableStateOf<Triple<CaseRecord, List<CaseRecord>, List<Uri>>?>(null) }
                var backupMenu by remember { mutableStateOf(false) }
                var exportMenu by remember { mutableStateOf(false) }
                var exportFormatDialog by remember { mutableStateOf(false) }
                var pendingExportScope by androidx.compose.runtime.saveable.rememberSaveable(
                    stateSaver = androidx.compose.runtime.saveable.Saver<BackupScope?, String>(
                        save = { it?.name ?: "" },
                        restore = { saved -> saved.takeIf { it.isNotBlank() }?.let { BackupScope.valueOf(it) } }
                    )
                ) { mutableStateOf(null) }
                var pendingExportFormat by remember { mutableStateOf("csv") }
                var backupPasswordDialog by remember { mutableStateOf(false) }
                var restorePasswordDialog by remember { mutableStateOf(false) }
                var backupPassword by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
                var pendingBackupScope by androidx.compose.runtime.saveable.rememberSaveable(
                    stateSaver = androidx.compose.runtime.saveable.Saver<BackupScope?, String>(
                        save = { it?.name ?: "" },
                        restore = { saved -> saved.takeIf { it.isNotBlank() }?.let { BackupScope.valueOf(it) } }
                    )
                ) { mutableStateOf(null) }
                var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
                var operationMessage by remember { mutableStateOf<String?>(null) }
                var backupBusy by remember { mutableStateOf(false) }
                var backupProgress by remember { mutableStateOf("آماده‌سازی...") }
                var backupProgressPercent by remember { mutableStateOf<Float?>(null) }
                var attachmentDownloadBusy by remember { mutableStateOf(false) }
                var attachmentDownloadProgress by remember { mutableStateOf<Float?>(null) }
                var attachmentDownloadText by remember { mutableStateOf("") }
                var attachmentTarget by remember { mutableStateOf<Pair<String, Long>?>(null) }
                var editingRecord by remember { mutableStateOf<Pair<String, Long>?>(null) }
                var detailsTarget by remember { mutableStateOf<Pair<String, Long>?>(null) }
                var detailAttachments by remember { mutableStateOf<List<AttachmentRecord>>(emptyList()) }
                LaunchedEffect(detailsTarget) {
                    val target = detailsTarget
                    detailAttachments = emptyList()
                    if (target != null) {
                        detailAttachments = withContext(Dispatchers.IO) {
                            db.attachmentDao().getForOwner(target.first, target.second)
                        }
                    }
                }
                var selectionMode by remember { mutableStateOf(false) }
                var selectedIds by remember { mutableStateOf(setOf<Long>()) }
                var bulkDeleteConfirm by remember { mutableStateOf(false) }
                var pendingRecordDownloadItems by androidx.compose.runtime.saveable.rememberSaveable(
                    stateSaver = androidx.compose.runtime.saveable.Saver<List<RecordDownloadItem>, String>(
                        save = { rows -> org.json.JSONArray().apply {
                            rows.forEach { row -> put(org.json.JSONObject().put("id", row.id).put("title", row.title).put("face", row.facePhotoUri)) }
                        }.toString() },
                        restore = { saved -> runCatching {
                            val array = org.json.JSONArray(saved)
                            List(array.length()) { index ->
                                val row = array.getJSONObject(index)
                                RecordDownloadItem(row.getLong("id"), row.optString("title"), row.optString("face"))
                            }
                        }.getOrDefault(emptyList()) }
                    )
                ) { mutableStateOf(emptyList()) }
                var pendingRecordDownloadOwnerType by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("person") }
                var pendingFacePhotoUri by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
                var pendingFacePhotoName by remember { mutableStateOf("عکس-چهره.jpg") }
                val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                    externalPickerInProgress = false
                    val scope = pendingBackupScope
                    if (uri != null && scope != null) {
                        val secret = backupPassword.toCharArray()
                        backupBusy = true
                        backupProgress = "آماده‌سازی فایل پشتیبان..."
                        backupProgressPercent = 0f
                        lifecycleScope.launch {
                            try {
                                val result = BackupManager.createBackup(this@MainActivity, db, scope, uri, secret) { stage ->
                                    runOnUiThread {
                                        backupProgressPercent = Regex("^\\[(\\d{1,3})%]").find(stage)?.groupValues?.get(1)?.toFloatOrNull()
                                        backupProgress = stage.substringAfter("] ", stage)
                                    }
                                }
                                operationMessage = "پشتیبان ${scope.title} ساخته شد. رکوردها: ${result.records}، پیوست‌های ذخیره‌شده: ${result.attachments}، پیوست‌های در دسترس نبودند: ${result.missingAttachments}"
                            } catch (e: Exception) {
                                operationMessage = "ساخت پشتیبان ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                            } finally {
                                backupBusy = false
                                backupProgress = ""
                                backupProgressPercent = null
                                backupPassword = ""
                            }
                        }
                    }
                    pendingBackupScope = null
                    if (uri == null) backupPassword = ""
                }
                val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    externalPickerInProgress = false
                    if (uri != null) {
                        pendingRestoreUri = uri
                        restorePasswordDialog = true
                    }
                }
                val handleDataExport: (Uri?) -> Unit = { uri ->
                    externalPickerInProgress = false
                    val scope = pendingExportScope
                    if (uri != null && scope != null) {
                        backupBusy = true
                        lifecycleScope.launch {
                            try {
                                val count = ExportManager.export(this@MainActivity, db, scope, pendingExportFormat, uri)
                                operationMessage = "خروجی ${scope.title} با موفقیت ساخته شد. تعداد رکوردها: $count"
                            } catch (e: Exception) {
                                operationMessage = "ساخت خروجی ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                            } finally {
                                backupBusy = false
                                pendingExportScope = null
                            }
                        }
                    } else pendingExportScope = null
                }
                val csvExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { handleDataExport(it) }
                val xlsxExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { handleDataExport(it) }
                val docxExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) { handleDataExport(it) }
                val pdfExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { handleDataExport(it) }
                val recordZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
                    externalPickerInProgress = false
                    val items = pendingRecordDownloadItems
                    val ownerType = pendingRecordDownloadOwnerType
                    if (destination != null && items.isNotEmpty()) lifecycleScope.launch {
                        attachmentDownloadBusy = true
                        attachmentDownloadProgress = 0f
                        attachmentDownloadText = "آماده‌سازی فایل‌های پیوست"
                        try {
                            val result = withContext(Dispatchers.IO) {
                                RecordDownloadManager.exportSelectedRecordsZip(this@MainActivity, db.attachmentDao(), items, destination, ownerType) { done, total, name ->
                                    runOnUiThread {
                                        attachmentDownloadProgress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else null
                                        attachmentDownloadText = if (total > 0L) "$name - ${(done * 100 / total).coerceIn(0L, 100L)}٪"
                                            else "$name - ${done / (1024 * 1024)} مگابایت دریافت شده"
                                    }
                                }
                            }
                            operationMessage = "دانلود گروهی انجام شد: ${result.first} فایل؛ ناموفق: ${result.second}"
                        } catch (e: Exception) {
                            operationMessage = "دانلود گروهی ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                        } finally {
                            attachmentDownloadBusy = false
                            attachmentDownloadProgress = null
                            attachmentDownloadText = ""
                            pendingRecordDownloadItems = emptyList()
                        }
                    } else pendingRecordDownloadItems = emptyList()
                }
                val facePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { destination ->
                    externalPickerInProgress = false
                    val source = pendingFacePhotoUri
                    if (destination != null && source.isNotBlank()) lifecycleScope.launch {
                        attachmentDownloadBusy = true
                        attachmentDownloadProgress = 0f
                        attachmentDownloadText = "آماده‌سازی عکس چهره"
                        try {
                            withContext(Dispatchers.IO) {
                                RecordDownloadManager.saveUri(this@MainActivity, Uri.parse(source), destination) { done, total ->
                                    runOnUiThread {
                                        attachmentDownloadProgress = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else null
                                        attachmentDownloadText = if (total > 0L) "عکس چهره - ${(done * 100 / total).coerceIn(0L, 100L)}٪"
                                            else "عکس چهره - ${done / (1024 * 1024)} مگابایت دریافت شده"
                                    }
                                }
                            }
                            operationMessage = "عکس چهره ذخیره شد."
                        } catch (e: Exception) {
                            operationMessage = "ذخیره عکس چهره ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                        } finally {
                            attachmentDownloadBusy = false
                            attachmentDownloadProgress = null
                            attachmentDownloadText = ""
                            pendingFacePhotoUri = ""
                        }
                    } else pendingFacePhotoUri = ""
                }
                val q = search.trim().lowercase()
                val fv = filterValue.trim().lowercase()
                val peopleShown = people.filter { record -> (q.isBlank() || record.toString().lowercase().contains(q)) && (fv.isBlank() || recordFieldValue(record, filterField).lowercase().contains(fv)) }
                    .let { rows -> when(sortMode) { "oldest" -> rows.sortedBy { it.createdAt }; "name_asc" -> rows.sortedBy { it.fullName.lowercase() }; "name_desc" -> rows.sortedByDescending { it.fullName.lowercase() }; "event_newest" -> rows.sortedByDescending { it.arrestDate }; else -> rows.sortedByDescending { it.createdAt } } }
                val foreignShown = foreigners.filter { record -> (q.isBlank() || record.toString().lowercase().contains(q)) && (fv.isBlank() || recordFieldValue(record, filterField).lowercase().contains(fv)) }
                    .let { rows -> when(sortMode) { "oldest" -> rows.sortedBy { it.createdAt }; "name_asc" -> rows.sortedBy { it.fullName.lowercase() }; "name_desc" -> rows.sortedByDescending { it.fullName.lowercase() }; else -> rows.sortedByDescending { it.createdAt } } }
                val watchShown = watches.filter { record -> (q.isBlank() || record.toString().lowercase().contains(q)) && (fv.isBlank() || recordFieldValue(record, filterField).lowercase().contains(fv)) }
                    .let { rows -> when(sortMode) { "oldest" -> rows.sortedBy { it.createdAt }; "name_asc" -> rows.sortedBy { it.shape.lowercase() }; "name_desc" -> rows.sortedByDescending { it.shape.lowercase() }; else -> rows.sortedByDescending { it.createdAt } } }
                val virtualShown = virtualRecords.filter { record -> (q.isBlank() || record.toString().lowercase().contains(q)) && (fv.isBlank() || recordFieldValue(record, filterField).lowercase().contains(fv)) }
                    .let { rows -> when(sortMode) { "oldest" -> rows.sortedBy { it.createdAt }; "name_asc" -> rows.sortedBy { it.fullName.lowercase() }; "name_desc" -> rows.sortedByDescending { it.fullName.lowercase() }; else -> rows.sortedByDescending { it.createdAt } } }
                val filterOptions = when(page) {
                    Page.PEOPLE -> listOf("*" to "همه فیلدها", "fullName" to "نام و نام خانوادگی", "nationalId" to "کد ملی", "fatherName" to "نام پدر", "birthDate" to "تاریخ تولد", "mobile" to "شماره همراه", "occupation" to "شغل", "education" to "تحصیلات", "arrestDate" to "تاریخ دستگیری", "arrestReason" to "شرح رویداد", "arrestLocation" to "محل رویداد", "arrestTopics" to "موضوعات", "capturingUnit" to "رده اقدام‌کننده", "vehicleKind" to "نوع وسیله نقلیه", "notes" to "یادداشت")
                    Page.FOREIGN -> listOf("*" to "همه فیلدها", "fullName" to "نام و نام خانوادگی", "fatherName" to "نام پدر", "uniqueId" to "شناسه یکتا", "foreignerNumber" to "شماره اتباع", "mobile" to "شماره همراه", "residenceAddress" to "نشانی سکونت", "occupation" to "شغل", "legalStatus" to "وضعیت اقامت", "passportNumber" to "گذرنامه", "amayeshCardNumber" to "کارت آمایش", "hostFullName" to "نام میزبان")
                    Page.WATCH -> listOf("*" to "همه فیلدها", "shape" to "عنوان مشاهده", "estimatedAltitude" to "ارتفاع", "lightDescription" to "شرح نور و رنگ", "observedPath" to "مسیر مشاهده", "observationPlace" to "محل مشاهده", "soundDescription" to "شرح صدا", "latitude" to "عرض جغرافیایی", "longitude" to "طول جغرافیایی", "notes" to "یادداشت")
                    Page.VIRTUAL_SPACE -> listOf("*" to "همه فیلدها", "fullName" to "نام", "mobile" to "شماره همراه", "publishingPlatform" to "بستر نشر", "userId" to "شناسه کاربری", "topic" to "موضوع", "description" to "توضیحات")
                }
                val visibleRecordIds = when (page) {
                    Page.PEOPLE -> peopleShown.map { it.id }
                    Page.FOREIGN -> foreignShown.map { it.id }
                    Page.WATCH -> watchShown.map { it.id }
                    Page.VIRTUAL_SPACE -> virtualShown.map { it.id }
                }
                val selectedDownloadItems = when (page) {
                    Page.PEOPLE -> peopleShown.filter { it.id in selectedIds }.map { RecordDownloadItem(it.id, it.fullName, it.facePhotoUri) }
                    Page.FOREIGN -> foreignShown.filter { it.id in selectedIds }.map { RecordDownloadItem(it.id, it.fullName, it.facePhotoUri) }
                    Page.WATCH -> watchShown.filter { it.id in selectedIds }.map { RecordDownloadItem(it.id, it.shape.ifBlank { "مشاهده" }) }
                    Page.VIRTUAL_SPACE -> virtualShown.filter { it.id in selectedIds }.map { RecordDownloadItem(it.id, it.fullName.ifBlank { "فضای مجازی" }) }
                }
                val selectedDownloadOwnerType = when (page) {
                    Page.PEOPLE -> "person"
                    Page.FOREIGN -> "foreign"
                    Page.WATCH -> "watch"
                    Page.VIRTUAL_SPACE -> "virtual_space"
                }
                Scaffold(topBar = { TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF06251F), titleContentColor = Color(0xFFFFE6A6), actionIconContentColor = Color(0xFFE6C36A)),
                    navigationIcon = { IconButton(onClick = { if (showBackupSettings) showBackupSettings=false else if (dashboard) showMainMenu = true else { dashboard = true; analytics=false; search=""; selectionMode=false; selectedIds=emptySet() } }) { Icon(if (dashboard && !showBackupSettings) Icons.Default.Menu else Icons.Default.ArrowBack, contentDescription = if (showBackupSettings) "بازگشت" else if (dashboard) "منو" else "بازگشت به داشبورد") } },
                    title = { Text(if (showBackupSettings) "تنظیمات و پشتیبان‌گیری" else if (dashboard) "سامانه امام رضا (ع)" else when(page) { Page.PEOPLE -> "فهرست افراد"; Page.FOREIGN -> "فهرست اتباع"; Page.WATCH -> "فهرست دیده‌بان"; Page.VIRTUAL_SPACE -> "فهرست فضای مجازی" }, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
                    actions = {
                        IconButton(onClick = { showMainMenu = true }) { Icon(if (dashboard) Icons.Default.Settings else Icons.Default.MoreVert, contentDescription = if (dashboard) "تنظیمات" else "منو") }
                        DropdownMenu(expanded = showMainMenu, onDismissRequest = { showMainMenu = false }) {
                            DropdownMenuItem(text = { Text("فهرست افراد") }, onClick = { page=Page.PEOPLE; dashboard=false; search=""; analytics=false; selectionMode=false; selectedIds=emptySet(); showMainMenu=false })
                            DropdownMenuItem(text = { Text("فهرست اتباع") }, onClick = { page=Page.FOREIGN; dashboard=false; search=""; analytics=false; selectionMode=false; selectedIds=emptySet(); showMainMenu=false })
                            DropdownMenuItem(text = { Text("فهرست دیده‌بان") }, onClick = { page=Page.WATCH; dashboard=false; search=""; analytics=false; selectionMode=false; selectedIds=emptySet(); showMainMenu=false })
                            DropdownMenuItem(text = { Text("فهرست فضای مجازی") }, onClick = { page=Page.VIRTUAL_SPACE; dashboard=false; search=""; analytics=false; selectionMode=false; selectedIds=emptySet(); showMainMenu=false })
                            Divider()
                            if (!dashboard && !showBackupSettings) DropdownMenuItem(text = { Text("انتخاب گروهی پرونده‌ها") }, onClick = {
                                selectionMode = true
                                selectedIds = emptySet()
                                showMainMenu = false
                            })
                            DropdownMenuItem(text = { Text("تحلیل و آماردهی") }, onClick = { showMainMenu=false; if (dashboard) analyticsSectionDialog=true else { analytics=true; selectionMode=false; selectedIds=emptySet() } })
                            DropdownMenuItem(text = { Text("خروجی اطلاعات") }, onClick = { exportMenu=true; showMainMenu=false })
                            DropdownMenuItem(text = { Text("پشتیبان‌گیری و بازیابی") }, onClick = { showBackupSettings=true; showMainMenu=false })
                            DropdownMenuItem(text = { Text("تغییر رمز ورود") }, onClick = { showChangePassword=true; showMainMenu=false })
                            DropdownMenuItem(text = { Text("تنظیم ورود با اثر انگشت") }, onClick = { showBiometricSettings=true; showMainMenu=false })
                            DropdownMenuItem(text = { Text(if (licenseIssuer == null) "فعال‌سازی مجوز" else "صدور مجوز") }, onClick = { showLicenseDialog=true; showMainMenu=false })
                        }
                        DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                            DropdownMenuItem(text = { Text("خروجی همین بخش") }, onClick = {
                                exportMenu = false
                                pendingExportScope = when(page) { Page.PEOPLE -> BackupScope.PEOPLE; Page.FOREIGN -> BackupScope.FOREIGN; Page.WATCH -> BackupScope.WATCH; Page.VIRTUAL_SPACE -> BackupScope.VIRTUAL_SPACE }
                                exportFormatDialog = true
                            })
                            DropdownMenuItem(text = { Text("خروجی همه بخش‌ها") }, onClick = { exportMenu=false; pendingExportScope=BackupScope.ALL; exportFormatDialog=true })
                        }
                        DropdownMenu(expanded = backupMenu, onDismissRequest = { backupMenu = false }) {
                            DropdownMenuItem(text = { Text("پشتیبان همین بخش") }, onClick = {
                                backupMenu=false
                                pendingBackupScope = when(page) { Page.PEOPLE -> BackupScope.PEOPLE; Page.FOREIGN -> BackupScope.FOREIGN; Page.WATCH -> BackupScope.WATCH; Page.VIRTUAL_SPACE -> BackupScope.VIRTUAL_SPACE }
                                backupPasswordDialog=true
                            })
                            DropdownMenuItem(text = { Text("پشتیبان همه بخش‌ها") }, onClick = { backupMenu=false; pendingBackupScope=BackupScope.ALL; backupPasswordDialog=true })
                            DropdownMenuItem(text = { Text("بازیابی و ادغام پشتیبان") }, onClick = { backupMenu=false; externalPickerInProgress=true; importLauncher.launch(arrayOf("*/*")) })
                        }
                    }
                ) }, floatingActionButton = { if (!dashboard) FloatingActionButton(onClick = { form = true }, containerColor = Color(0xFF00B982), contentColor = Color.White) { Icon(Icons.Default.Add, contentDescription = "ثبت پرونده") } }) { pad ->
                    Column(
                        Modifier.fillMaxSize()
                            .background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    listOf(
                                        androidx.compose.ui.graphics.Color(0xFF061F1B),
                                        androidx.compose.ui.graphics.Color(0xFF0A3029),
                                        androidx.compose.ui.graphics.Color(0xFF06251F)
                                    )
                                )
                            )
                            .drawBehind {
                                val w = size.width
                                val h = size.height
                                val ink = Color(0xFF78C9A6)
                                when {
                                    dashboard || showBackupSettings -> {
                                        val step = 58.dp.toPx()
                                        var y = 0f
                                        while (y < h) {
                                            var x = 0f
                                            while (x < w) {
                                                drawLine(ink.copy(alpha = 0.07f), androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(x + step * 0.48f, y + step * 0.48f), 1f)
                                                drawLine(ink.copy(alpha = 0.06f), androidx.compose.ui.geometry.Offset(x + step * 0.48f, y + step * 0.48f), androidx.compose.ui.geometry.Offset(x + step, y), 1f)
                                                x += step
                                            }
                                            y += step
                                        }
                                    }
                                    page == Page.PEOPLE -> {
                                        // اشخاص: نقش هندسی/اسلیمی ظریف با مدالیون‌های الهام‌گرفته از طرح مرجع
                                        val center = androidx.compose.ui.geometry.Offset(w * 0.18f, h * 0.78f)
                                        for (i in 0..5) {
                                            drawCircle(ink.copy(alpha = 0.035f + i * 0.006f), radius = (34 + i * 17).dp.toPx(), center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                                        }
                                        val step = 44.dp.toPx()
                                        var y = 0f
                                        while (y < h) {
                                            var x = 0f
                                            while (x < w) {
                                                drawLine(ink.copy(alpha = 0.035f), androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(x + step * 0.5f, y + step * 0.5f), 1.dp.toPx())
                                                drawLine(ink.copy(alpha = 0.035f), androidx.compose.ui.geometry.Offset(x + step * 0.5f, y + step * 0.5f), androidx.compose.ui.geometry.Offset(x + step, y), 1.dp.toPx())
                                                x += step
                                            }
                                            y += step
                                        }
                                        drawCircle(Color(0xFFE6C36A).copy(alpha = 0.08f), 5.dp.toPx(), center)
                                    }
                                    page == Page.FOREIGN -> {
                                        // اتباع: کره زمین و خطوط طول و عرض جغرافیایی، با نقش نقشه جهان
                                        val center = androidx.compose.ui.geometry.Offset(w * 0.78f, h * 0.72f)
                                        val radius = minOf(w, h) * 0.34f
                                        for (i in 0..4) {
                                            drawCircle(ink.copy(alpha = 0.045f), radius * (0.42f + i * 0.16f), center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                                        }
                                        drawLine(ink.copy(alpha = 0.045f), androidx.compose.ui.geometry.Offset(center.x - radius, center.y), androidx.compose.ui.geometry.Offset(center.x + radius, center.y), 1.dp.toPx())
                                        drawLine(ink.copy(alpha = 0.04f), androidx.compose.ui.geometry.Offset(center.x, center.y - radius), androidx.compose.ui.geometry.Offset(center.x, center.y + radius), 1.dp.toPx())
                                        for (factor in listOf(0.35f, 0.62f)) {
                                            drawOval(ink.copy(alpha = 0.055f), topLeft = androidx.compose.ui.geometry.Offset(center.x - radius * factor, center.y - radius), size = androidx.compose.ui.geometry.Size(radius * factor * 2f, radius * 2f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                                        }
                                        val map = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(w * 0.12f, h * 0.23f); cubicTo(w * 0.20f, h * 0.14f, w * 0.30f, h * 0.18f, w * 0.34f, h * 0.27f)
                                            cubicTo(w * 0.30f, h * 0.34f, w * 0.24f, h * 0.32f, w * 0.22f, h * 0.40f)
                                            cubicTo(w * 0.16f, h * 0.38f, w * 0.12f, h * 0.31f, w * 0.12f, h * 0.23f)
                                            moveTo(w * 0.42f, h * 0.42f); cubicTo(w * 0.50f, h * 0.36f, w * 0.58f, h * 0.41f, w * 0.56f, h * 0.50f)
                                            cubicTo(w * 0.53f, h * 0.59f, w * 0.49f, h * 0.66f, w * 0.46f, h * 0.61f)
                                            cubicTo(w * 0.43f, h * 0.55f, w * 0.39f, h * 0.50f, w * 0.42f, h * 0.42f)
                                        }
                                        drawPath(map, ink.copy(alpha = 0.055f))
                                    }
                                    page == Page.WATCH -> {
                                        // دیده‌بان: رادار پایش، حلقه‌های هدف و مسیرهای پروازی
                                        val center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.82f)
                                        val radius = minOf(w * 0.48f, h * 0.34f)
                                        for (i in 1..5) drawCircle(Color(0xFF28CFA0).copy(alpha = 0.075f - i * 0.008f), radius * i / 5f, center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()))
                                        for (angle in 0..7) {
                                            val a = angle * Math.PI / 4.0
                                            val end = androidx.compose.ui.geometry.Offset(center.x + kotlin.math.cos(a).toFloat() * radius, center.y + kotlin.math.sin(a).toFloat() * radius)
                                            drawLine(ink.copy(alpha = 0.07f), center, end, 1.dp.toPx())
                                        }
                                        drawLine(Color(0xFF28CFA0).copy(alpha = 0.08f), androidx.compose.ui.geometry.Offset(0f, center.y), androidx.compose.ui.geometry.Offset(w, center.y), 1.dp.toPx())
                                        drawLine(Color(0xFF28CFA0).copy(alpha = 0.08f), androidx.compose.ui.geometry.Offset(center.x, h * 0.42f), androidx.compose.ui.geometry.Offset(center.x, h), 1.dp.toPx())
                                        listOf(androidx.compose.ui.geometry.Offset(w * 0.22f, h * 0.22f), androidx.compose.ui.geometry.Offset(w * 0.76f, h * 0.35f), androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.68f)).forEachIndexed { index, point ->
                                            drawCircle(Color(0xFFE6C36A).copy(alpha = 0.18f), (3 + index).dp.toPx(), point)
                                            drawCircle(Color(0xFFE6C36A).copy(alpha = 0.08f), (10 + index * 3).dp.toPx(), point, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                                        }
                                        // نمادهای مینیمال ماهواره و پرنده‌های پایش در پس‌زمینه
                                        val satellite = androidx.compose.ui.geometry.Offset(w * 0.78f, h * 0.16f)
                                        drawLine(ink.copy(alpha = 0.09f), androidx.compose.ui.geometry.Offset(satellite.x - 18.dp.toPx(), satellite.y), androidx.compose.ui.geometry.Offset(satellite.x + 18.dp.toPx(), satellite.y), 2.dp.toPx())
                                        drawLine(ink.copy(alpha = 0.09f), androidx.compose.ui.geometry.Offset(satellite.x, satellite.y - 12.dp.toPx()), androidx.compose.ui.geometry.Offset(satellite.x, satellite.y + 12.dp.toPx()), 2.dp.toPx())
                                        drawCircle(ink.copy(alpha = 0.12f), 4.dp.toPx(), satellite)
                                    }
                                    else -> Unit
                                }
                            }
                            .padding(pad)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        if (showBackupSettings) {
                            BackupSettingsScreen(
                                onBackup = { scope -> pendingBackupScope=scope; backupPasswordDialog=true },
                                onRestore = { externalPickerInProgress=true; importLauncher.launch(arrayOf("*/*")) },
                                onExport = { scope -> pendingExportScope=scope; exportFormatDialog=true },
                                onSettings = { showChangePassword=true },
                                onAbout = { showAboutDialog=true }
                            )
                        } else if (dashboard) {
                            DashboardHome(people.size, foreigners.size, watches.size, virtualRecords.size,
                                onOpen = { selected -> page=selected; dashboard=false; search=""; analytics=false; selectionMode=false; selectedIds=emptySet() },
                                onAnalytics = { selected -> page=selected; dashboard=false; analytics=true; search=""; selectionMode=false; selectedIds=emptySet() },
                                onSettings = { showMainMenu=true })
                        } else {
                        if (!analytics) {
                            OutlinedTextField(
                                value = search, onValueChange = { search = it; if (selectionMode) selectedIds = emptySet() },
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                placeholder = { Text("جستجو در پرونده‌ها...") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                singleLine = true, shape = RoundedCornerShape(18.dp),
                                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF2C8061), unfocusedBorderColor = Color(0xFF285D4C),
                                    focusedContainerColor = Color(0xFF032D24), unfocusedContainerColor = Color(0xFF032D24)
                                )
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { filterMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text(filterOptions.firstOrNull { it.first == filterField }?.second ?: "فیلتر بر اساس")
                                    }
                                    DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                                        filterOptions.forEach { option -> DropdownMenuItem(text = { Text(option.second) }, onClick = { filterField = option.first; filterValue = ""; filterMenu = false }) }
                                    }
                                }
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { sortMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text(when(sortMode) { "oldest" -> "قدیمی‌ترین"; "name_asc" -> "الفبایی صعودی"; "name_desc" -> "الفبایی نزولی"; "event_newest" -> "تاریخ دستگیری"; else -> "جدیدترین ثبت" })
                                    }
                                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                        listOf("newest" to "جدیدترین ثبت", "oldest" to "قدیمی‌ترین ثبت", "event_newest" to "تاریخ دستگیری/رویداد", "name_asc" to "الفبایی صعودی", "name_desc" to "الفبایی نزولی").forEach { option ->
                                            DropdownMenuItem(text = { Text(option.second) }, onClick = { sortMode = option.first; sortMenu = false })
                                        }
                                    }
                                }
                            }
                            if (filterField != "*") {
                                OutlinedTextField(value = filterValue, onValueChange = { filterValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("مقدار فیلتر") }, singleLine = true)
                            }
                            if (selectionMode) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Text("${selectedIds.size} انتخاب", color = Color(0xFFFFE6A6))
                                        TextButton(onClick = {
                                            selectedIds = if (visibleRecordIds.isNotEmpty() && selectedIds.containsAll(visibleRecordIds)) emptySet() else visibleRecordIds.toSet()
                                        }) { Text(if (visibleRecordIds.isNotEmpty() && selectedIds.containsAll(visibleRecordIds)) "لغو انتخاب همه" else "انتخاب همه") }
                                        TextButton(onClick = { selectionMode=false; selectedIds=emptySet() }) { Text("لغو") }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            enabled = selectedIds.isNotEmpty(),
                                            onClick = {
                                                pendingRecordDownloadItems = selectedDownloadItems
                                                pendingRecordDownloadOwnerType = selectedDownloadOwnerType
                                                externalPickerInProgress = true
                                                recordZipLauncher.launch("پرونده‌های-انتخاب‌شده.zip")
                                            }
                                        ) { Text("دانلود عکس و مستندات ZIP") }
                                        TextButton(onClick = { bulkDeleteConfirm=selectedIds.isNotEmpty() }, enabled=selectedIds.isNotEmpty()) { Text("حذف گروهی") }
                                    }
                                }
                            }
                        } else {
                            OutlinedButton(onClick = { analytics=false }, modifier = Modifier.fillMaxWidth()) { Text("بازگشت به فهرست پرونده‌ها") }
                        }
                        if (analytics) {
                            Box(Modifier.weight(1f)) {
                            when(page) {
                                Page.PEOPLE -> SectionAnalytics("تحلیل اشخاص", people.size, listOf(
                                    "دارای کد ملی" to people.count { it.nationalId.isNotBlank() },
                                    "دارای شماره همراه" to people.count { it.mobile.isNotBlank() },
                                    "دارای نشانی منزل" to people.count { it.homeAddress.isNotBlank() },
                                    "دارای اطلاعات شغلی" to people.count { it.occupation.isNotBlank() },
                                    "دارای موضوع ثبت‌شده" to people.count { it.arrestTopics.isNotBlank() },
                                    "دارای اطلاعات وسیله نقلیه" to people.count { it.vehicle.isNotBlank() },
                                    "دارای مستندات متنی" to people.count { it.evidence.isNotBlank() },
                                    "دارای یادداشت" to people.count { it.notes.isNotBlank() },
                                    "دارای عکس چهره" to people.count { it.facePhotoUri.isNotBlank() }
                                ) + frequencyRows("روند ثبت ماهانه", people.map { monthLabel(it.createdAt) }) + frequencyRows("موضوعات پرتکرار", people.flatMap { it.arrestTopics.split("|") }.filter { it.isNotBlank() }) +
                                    frequencyRows("گروه‌های شغلی پرتکرار", people.map { it.occupation }.filter { it.isNotBlank() }) +
                                    frequencyRows("توزیع جنسیت ثبت‌شده", people.map { it.gender }.filter { it.isNotBlank() }))
                                Page.FOREIGN -> SectionAnalytics("تحلیل اتباع", foreigners.size, listOf(
                                    "دارای شناسه یکتا" to foreigners.count { it.uniqueId.isNotBlank() },
                                    "دارای شماره اتباع" to foreigners.count { it.foreignerNumber.isNotBlank() },
                                    "دارای شماره همراه" to foreigners.count { it.mobile.isNotBlank() },
                                    "دارای گذرنامه" to foreigners.count { it.passportNumber.isNotBlank() },
                                    "دارای کارت آمایش" to foreigners.count { it.amayeshCardNumber.isNotBlank() },
                                    "دارای میزبان ثبت‌شده" to foreigners.count { it.hostFullName.isNotBlank() },
                                    "دارای نشانی سکونت" to foreigners.count { it.residenceAddress.isNotBlank() },
                                    "دارای اطلاعات شغلی" to foreigners.count { it.occupation.isNotBlank() },
                                    "دارای عکس چهره" to foreigners.count { it.facePhotoUri.isNotBlank() }
                                ) + frequencyRows("روند ثبت ماهانه", foreigners.map { monthLabel(it.createdAt) }) + frequencyRows("وضعیت‌های اقامت", foreigners.map { it.legalStatus }.filter { it.isNotBlank() }) +
                                    frequencyRows("توزیع جنسیت ثبت‌شده", foreigners.map { it.gender }.filter { it.isNotBlank() }) +
                                    frequencyRows("وضعیت تأهل", foreigners.map { it.maritalStatus }.filter { it.isNotBlank() }))
                                Page.VIRTUAL_SPACE -> SectionAnalytics("تحلیل فضای مجازی", virtualRecords.size, listOf(
                                    "دارای نام ثبت‌شده" to virtualRecords.count { it.fullName.isNotBlank() },
                                    "دارای شماره موبایل" to virtualRecords.count { it.mobile.isNotBlank() },
                                    "دارای بستر نشر" to virtualRecords.count { it.publishingPlatform.isNotBlank() },
                                    "دارای شناسه کاربری" to virtualRecords.count { it.userId.isNotBlank() },
                                    "دارای موضوع" to virtualRecords.count { it.topic.isNotBlank() },
                                    "دارای توضیحات" to virtualRecords.count { it.description.isNotBlank() }
                                ) + frequencyRows("روند ثبت ماهانه", virtualRecords.map { monthLabel(it.createdAt) }) +
                                    frequencyRows("بسترهای نشر پرتکرار", virtualRecords.map { it.publishingPlatform }.filter { it.isNotBlank() }) +
                                    frequencyRows("موضوعات پرتکرار", virtualRecords.map { it.topic }.filter { it.isNotBlank() }))
                                Page.WATCH -> SectionAnalytics("تحلیل دیده‌بان", watches.size, listOf(
                                    "دارای محل ثبت‌شده" to watches.count { it.observationPlace.isNotBlank() },
                                    "دارای مختصات کامل" to watches.count { it.latitude.isNotBlank() && it.longitude.isNotBlank() },
                                    "دارای شرح نور و رنگ" to watches.count { it.lightDescription.isNotBlank() },
                                    "دارای شرح صدا" to watches.count { it.soundDescription.isNotBlank() },
                                    "دارای شرح مسیر" to watches.count { it.observedPath.isNotBlank() },
                                    "دارای ارتفاع تقریبی" to watches.count { it.estimatedAltitude.isNotBlank() },
                                    "دارای یادداشت" to watches.count { it.notes.isNotBlank() },
                                    "دارای رسانه پیوست‌شده" to watches.count { it.mediaUris.isNotBlank() }
                                ) + frequencyRows("روند ثبت ماهانه", watches.map { monthLabel(it.createdAt) }) + frequencyRows("محل‌های پرتکرار", watches.map { it.observationPlace }.filter { it.isNotBlank() }) +
                                    frequencyRows("شرح‌های نور و رنگ پرتکرار", watches.map { it.lightDescription }.filter { it.isNotBlank() }) +
                                    frequencyRows("شرح‌های صوتی پرتکرار", watches.map { it.soundDescription }.filter { it.isNotBlank() }))
                            }
                            }
                        } else when(page) {
                            Page.PEOPLE -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                                items(peopleShown, key = { it.id }) { r ->
                                    ItemCard(r.fullName, "کد ملی: " + r.nationalId, "تاریخ ثبت: " + date(r.createdAt), selectionMode, selectedIds.contains(r.id), { selectedIds = if (selectedIds.contains(r.id)) selectedIds - r.id else selectedIds + r.id }, onEdit = { editingRecord = "person" to r.id }, onDetails = { detailsTarget = "person" to r.id }, onAttachments = { attachmentTarget = "person" to r.id }, facePhotoUri = r.facePhotoUri,
                                        onDownloadFace = {
                                            pendingFacePhotoUri = r.facePhotoUri
                                            val mime = this@MainActivity.contentResolver.getType(Uri.parse(r.facePhotoUri)).orEmpty()
                                            val ext = mime.substringAfter('/', "jpeg").substringBefore(';').let { if (it == "jpeg") "jpg" else it }.takeIf { it.matches(Regex("[A-Za-z0-9]{2,5}")) } ?: "jpg"
                                            pendingFacePhotoName = "عکس-چهره-${r.id}.$ext"
                                            externalPickerInProgress = true
                                            facePhotoLauncher.launch(pendingFacePhotoName)
                                        }) {
                                        lifecycleScope.launch { AttachmentManagerStore.deleteForOwner(this@MainActivity, db.attachmentDao(), "person", r.id); db.caseDao().delete(r) }
                                    }
                                }
                            }
                            Page.FOREIGN -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                                items(foreignShown, key = { it.id }) { r ->
                                    ItemCard(r.fullName, "شناسه: " + (r.uniqueId.ifBlank { r.foreignerNumber }), "تاریخ ثبت: " + date(r.createdAt), selectionMode, selectedIds.contains(r.id), { selectedIds = if (selectedIds.contains(r.id)) selectedIds - r.id else selectedIds + r.id }, onEdit = { editingRecord = "foreign" to r.id }, onDetails = { detailsTarget = "foreign" to r.id }, onAttachments = { attachmentTarget = "foreign" to r.id }, facePhotoUri = r.facePhotoUri,
                                        onDownloadFace = {
                                            pendingFacePhotoUri = r.facePhotoUri
                                            val mime = this@MainActivity.contentResolver.getType(Uri.parse(r.facePhotoUri)).orEmpty()
                                            val ext = mime.substringAfter('/', "jpeg").substringBefore(';').let { if (it == "jpeg") "jpg" else it }.takeIf { it.matches(Regex("[A-Za-z0-9]{2,5}")) } ?: "jpg"
                                            pendingFacePhotoName = "عکس-چهره-${r.id}.$ext"
                                            externalPickerInProgress = true
                                            facePhotoLauncher.launch(pendingFacePhotoName)
                                        }) {
                                        lifecycleScope.launch { AttachmentManagerStore.deleteForOwner(this@MainActivity, db.attachmentDao(), "foreign", r.id); db.foreignRecordDao().delete(r) }
                                    }
                                }
                            }
                            Page.WATCH -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                                items(watchShown, key = { it.id }) { r ->
                                    ItemCard(r.shape.ifBlank { "مشاهده بدون عنوان" }, "محل: " + r.observationPlace, "تاریخ ثبت: " + date(r.createdAt), selectionMode, selectedIds.contains(r.id), { selectedIds = if (selectedIds.contains(r.id)) selectedIds - r.id else selectedIds + r.id }, onEdit = { editingRecord = "watch" to r.id }, onDetails = { detailsTarget = "watch" to r.id }, onAttachments = { attachmentTarget = "watch" to r.id }) {
                                        lifecycleScope.launch { AttachmentManagerStore.deleteForOwner(this@MainActivity, db.attachmentDao(), "watch", r.id); db.observationDao().delete(r) }
                                    }
                                }
                            }
                            Page.VIRTUAL_SPACE -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                                items(virtualShown, key = { it.id }) { r ->
                                    ItemCard(r.fullName.ifBlank { "ثبت فضای مجازی" }, "شناسه: " + r.userId.ifBlank { r.publishingPlatform }, "تاریخ ثبت: " + date(r.createdAt), selectionMode, selectedIds.contains(r.id), { selectedIds = if (selectedIds.contains(r.id)) selectedIds - r.id else selectedIds + r.id }, onEdit = { editingRecord = "virtual_space" to r.id }, onDetails = { detailsTarget = "virtual_space" to r.id }, onAttachments = { attachmentTarget = "virtual_space" to r.id }) {
                                        lifecycleScope.launch { AttachmentManagerStore.deleteForOwner(this@MainActivity, db.attachmentDao(), "virtual_space", r.id); db.virtualSpaceDao().delete(r) }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
                if(form) when(page) {
                    Page.PEOPLE -> FieldsDialog("ثبت پرونده شخص", personFields, { form=false }, saveResetKey = saveResetKey,
                        onExternalActivityStart = { externalPickerInProgress = true },
                        onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                        val name=v["name"].orEmpty().trim()
                        if(name.isNotBlank()) lifecycleScope.launch {
                            val r=CaseRecord(fullName=name, fatherName=v["father"].orEmpty(), nationalId=v["nid"].orEmpty(),
                                birthDate=v["birth"].orEmpty(), occupation=v["job"].orEmpty(), education=v["education"].orEmpty(),
                                mobile=v["mobile"].orEmpty(), relativesPhones=v["relatives"].orEmpty(), homePhone=v["homePhone"].orEmpty(),
                                homeAddress=v["home"].orEmpty(), workAddress=v["work"].orEmpty(), arrestDate=v["eventDate"].orEmpty(),
                                arrestReason=v["event"].orEmpty(), arrestLocation=v["eventPlace"].orEmpty(), evidence=v["evidence"].orEmpty(),
                                vehicle=listOf(v["carKind"],v["carColor"],v["carPlate2"],v["carPlate3"],v["carLetter"],v["carIran"],v["motoKind"],v["motoColor"],v["motoIran"],v["motoPlate"]).filterNotNull().joinToString(" | "),
                                capturingUnit=v["unit"].orEmpty(), facePhotoUri=v["facePhoto"].orEmpty(), notes=v["notes"].orEmpty(), gender=v["gender"].orEmpty(),
                                receivingOfficer=v["receiver"].orEmpty(), arrestTime=v["arrestTime"].orEmpty(),
                                vehicleKind=listOf(v["carKind"],v["motoKind"]).filterNotNull().joinToString(" / "),
                                vehicleColor=listOf(v["carColor"],v["motoColor"]).filterNotNull().joinToString(" / "),
                                carPlateTwoDigits=v["carPlate2"].orEmpty(), carPlateThreeDigits=v["carPlate3"].orEmpty(),
                                carPlateLetter=v["carLetter"].orEmpty(), carPlateIranCode=v["carIran"].orEmpty(),
                                motorcycleKind=v["motoKind"].orEmpty(), motorcycleColor=v["motoColor"].orEmpty(),
                                motorcyclePlateIranCode=v["motoIran"].orEmpty(), motorcyclePlateNumber=v["motoPlate"].orEmpty(),
                                arrestTopics=listOf("تجمعات","سلاح و تجهیزات ممنوعه","شعارنویسی","آتش زدن بنر یا اماکن","سایر موضوعات امنیتی","مواد مخدر","مشروبات الکلی","سلاح سرد","اراذل و اوباش","سایر موضوعات").filter { v["topic:$it"]=="true" }.joinToString("|"))
                            val matches=db.caseDao().findPossibleDuplicates(r.nationalId,r.mobile,r.fullName,r.fatherName)
                            val draftDocs = draftAttachmentUris(v)
                            if(matches.isEmpty()) {
                                val newId = db.caseDao().insert(r)
                                draftDocs.forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "person", newId, it) }
                                form=false
                            } else duplicate=Triple(r, matches, draftDocs)
                        }
                    }
                    Page.FOREIGN -> FieldsDialog("ثبت پرونده اتباع", foreignFields, { form=false },
                        onExternalActivityStart = { externalPickerInProgress = true },
                        onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                        val name=v["name"].orEmpty().trim()
                        if(name.isNotBlank()) lifecycleScope.launch {
                            val newId = db.foreignRecordDao().insert(ForeignRecord(fullName=name, fatherName=v["father"].orEmpty(),
                                uniqueId=v["uid"].orEmpty(), foreignerNumber=v["number"].orEmpty(), mobile=v["mobile"].orEmpty(),
                                relativesMobile=v["relatives"].orEmpty(), phoneSerial1=v["serial1"].orEmpty(), phoneSerial2=v["serial2"].orEmpty(),
                                residenceAddress=v["home"].orEmpty(), workAddress=v["work"].orEmpty(), occupation=v["job"].orEmpty(),
                                gender=v["gender"].orEmpty(), maritalStatus=v["marital"].orEmpty(), childrenCount=v["children"].orEmpty(),
                                legalStatus=v["legal"].orEmpty(), passportNumber=v["passport"].orEmpty(), serviceStatus=v["service"].orEmpty(),
                                amayeshCardNumber=v["amayesh"].orEmpty(), amayeshType=v["amayeshType"].orEmpty(),
                                familyStatus=v["family"].orEmpty(), bankCards=v["bankNotes"].orEmpty(), usedPhoneNumbers=v["usedPhones"].orEmpty(),
                                hostFullName=v["host"].orEmpty(), hostFatherName=v["hostFather"].orEmpty(),
                                hostNationalId=v["hostId"].orEmpty(), hostAddress=v["hostAddress"].orEmpty(),
                                facePhotoUri=v["facePhoto"].orEmpty()))
                            draftAttachmentUris(v).forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "foreign", newId, it) }
                            form=false
                        }
                    }
                    Page.WATCH -> FieldsDialog("ثبت مشاهده عمومی", watchFields, { form=false },
                        onExternalActivityStart = { externalPickerInProgress = true },
                        onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                        lifecycleScope.launch {
                            val newId = db.observationDao().insert(ObservationRecord(shape=v["title"].orEmpty(),
                                estimatedAltitude=v["altitude"].orEmpty(), lightDescription=v["light"].orEmpty(),
                                observedPath=v["path"].orEmpty(), observationPlace=v["place"].orEmpty(),
                                soundDescription=v["sound"].orEmpty(), latitude=v["lat"].orEmpty(),
                                longitude=v["lon"].orEmpty(), notes=v["notes"].orEmpty()))
                            draftAttachmentUris(v).forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "watch", newId, it) }
                            form=false
                        }
                    }
                    Page.VIRTUAL_SPACE -> VirtualSpaceDialog(
                        onClose = { form = false },
                        onExternalActivityStart = { externalPickerInProgress = true },
                        onExternalActivityFinish = { externalPickerInProgress = false }
                    ) { v, uris ->
                        lifecycleScope.launch {
                            val newId = db.virtualSpaceDao().insert(VirtualSpaceRecord(
                                fullName=v["name"].orEmpty().trim(),
                                mobile=v["mobile"].orEmpty().trim(),
                                publishingPlatform=v["platform"].orEmpty().trim(),
                                userId=v["userId"].orEmpty().trim(),
                                topic=v["topic"].orEmpty().trim(),
                                description=v["description"].orEmpty().trim()
                            ))
                            uris.forEach { uri ->
                                AttachmentManagerStore.addFromUri(
                                    this@MainActivity,
                                    db.attachmentDao(),
                                    "virtual_space",
                                    newId,
                                    uri
                                )
                            }
                            form=false
                        }
                    }
                }
                if (analyticsSectionDialog) {
                    AlertDialog(
                        onDismissRequest = { analyticsSectionDialog = false },
                        title = { Text("انتخاب بخش برای تحلیل و آماردهی") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    Page.PEOPLE to "آمار اشخاص",
                                    Page.FOREIGN to "آمار اتباع",
                                    Page.WATCH to "آمار دیده‌بان",
                                    Page.VIRTUAL_SPACE to "آمار فضای مجازی"
                                ).forEach { (selectedPage, label) ->
                                    OutlinedButton(
                                        onClick = {
                                            page = selectedPage
                                            dashboard = false
                                            analytics = true
                                            search = ""
                                            selectionMode = false
                                            selectedIds = emptySet()
                                            analyticsSectionDialog = false
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(label) }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { analyticsSectionDialog = false }) { Text("بستن") }
                        }
                    )
                }
                if (exportFormatDialog) {
                    AlertDialog(
                        onDismissRequest = { exportFormatDialog = false; pendingExportScope = null },
                        title = { Text("انتخاب قالب خروجی") },
                        text = { Text("قالب موردنظر را انتخاب کنید. در خروجی کلی، اطلاعات هر بخش در برگه یا قسمت جداگانه قرار می‌گیرد.") },
                        confirmButton = {
                            Column {
                                TextButton(onClick = {
                                    exportFormatDialog = false
                                    pendingExportFormat = "csv"
                                    val scope = pendingExportScope
                                    externalPickerInProgress = true
                                    csvExportLauncher.launch("emamreza-${scope?.name?.lowercase() ?: "data"}.csv")
                                }) { Text("CSV") }
                                TextButton(onClick = {
                                    exportFormatDialog = false
                                    pendingExportFormat = "xlsx"
                                    val scope = pendingExportScope
                                    externalPickerInProgress = true
                                    xlsxExportLauncher.launch("emamreza-${scope?.name?.lowercase() ?: "data"}.xlsx")
                                }) { Text("Excel (XLSX)") }
                                TextButton(onClick = {
                                    exportFormatDialog = false
                                    pendingExportFormat = "docx"
                                    val scope = pendingExportScope
                                    externalPickerInProgress = true
                                    docxExportLauncher.launch("emamreza-${scope?.name?.lowercase() ?: "data"}.docx")
                                }) { Text("Word (DOCX)") }
                                TextButton(onClick = {
                                    exportFormatDialog = false
                                    pendingExportFormat = "pdf"
                                    val scope = pendingExportScope
                                    externalPickerInProgress = true
                                    pdfExportLauncher.launch("emamreza-${scope?.name?.lowercase() ?: "data"}.pdf")
                                }) { Text("PDF") }
                            }
                        },
                        dismissButton = { TextButton(onClick = { exportFormatDialog = false; pendingExportScope = null }) { Text("انصراف") } }
                    )
                }
                if (backupPasswordDialog) {
                    AlertDialog(
                        onDismissRequest = { backupPasswordDialog = false; backupPassword = ""; pendingBackupScope = null },
                        title = { Text("رمزگذاری فایل پشتیبان") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("رمز باید حداقل ۸ نویسه و شامل حرف بزرگ و کوچک انگلیسی، عدد و علامت باشد. همین رمز برای بازیابی فایل لازم است.")
                                OutlinedTextField(
                                    value = backupPassword,
                                    onValueChange = { backupPassword = it },
                                    label = { Text("رمز پشتیبان‌گیری") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (PasswordSecurity.validate(backupPassword).valid) {
                                    val scope = pendingBackupScope
                                    backupPasswordDialog = false
                                    if (scope != null) {
                                        externalPickerInProgress = true
                                        exportLauncher.launch("emamreza-${scope.name.lowercase()}-backup.erbackup")
                                    }
                                } else operationMessage = PasswordSecurity.validate(backupPassword).message
                            }) { Text("ادامه") }
                        },
                        dismissButton = { TextButton(onClick = { backupPasswordDialog = false; backupPassword = ""; pendingBackupScope = null }) { Text("انصراف") } }
                    )
                }
                if (restorePasswordDialog) {
                    AlertDialog(
                        onDismissRequest = { restorePasswordDialog = false; backupPassword = ""; pendingRestoreUri = null },
                        title = { Text("بازیابی و ادغام اطلاعات") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("رمز فایل پشتیبان را وارد کنید. اطلاعات بازیابی‌شده به اطلاعات فعلی اضافه می‌شوند و جایگزین آن‌ها نخواهند شد.")
                                OutlinedTextField(
                                    value = backupPassword,
                                    onValueChange = { backupPassword = it },
                                    label = { Text("رمز فایل پشتیبان") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (backupPassword.length >= PasswordSecurity.MIN_LENGTH && pendingRestoreUri != null) {
                                    val uri = pendingRestoreUri!!
                                    val secret = backupPassword.toCharArray()
                                    restorePasswordDialog = false
                                    backupBusy = true
                                    backupProgress = "آماده‌سازی برای بازیابی..."
                                    backupProgressPercent = 0f
                                    lifecycleScope.launch {
                                        try {
                                            val result = BackupManager.restoreBackup(this@MainActivity, db, uri, secret) { stage ->
                                                runOnUiThread {
                                                    backupProgressPercent = Regex("^\\[(\\d{1,3})%]").find(stage)?.groupValues?.get(1)?.toFloatOrNull()
                                                    backupProgress = stage.substringAfter("] ", stage)
                                                }
                                            }
                                            operationMessage = "بازیابی و ادغام انجام شد. رکوردهای افزوده‌شده: ${result.records}، پیوست‌های بازیابی‌شده: ${result.attachments}، پیوست‌های ناقص: ${result.missingAttachments}"
                                        } catch (e: Exception) {
                                            operationMessage = "بازیابی انجام نشد: ${e.message ?: "رمز اشتباه یا فایل نامعتبر است."}"
                                        } finally {
                                            backupBusy = false
                                            backupProgressPercent = null
                                            backupProgress = ""
                                            backupPassword = ""
                                            pendingRestoreUri = null
                                        }
                                    }
                                } else operationMessage = "رمز باید حداقل ۸ نویسه داشته باشد."
                            }) { Text("بازیابی") }
                        },
                        dismissButton = { TextButton(onClick = { restorePasswordDialog = false; backupPassword = ""; pendingRestoreUri = null }) { Text("انصراف") } }
                    )
                }
                if (backupBusy) AlertDialog(
                    onDismissRequest = {},
                    title = { Text("در حال پردازش پشتیبان") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(backupProgress.ifBlank { "در حال پردازش..." }, fontWeight = FontWeight.SemiBold)
                            if (backupProgressPercent != null) {
                                LinearProgressIndicator(
                                    progress = (backupProgressPercent!! / 100f).coerceIn(0f, 1f),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text("${backupProgressPercent!!.toInt()}٪", modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text("در حال محاسبه پیشرفت", style = MaterialTheme.typography.bodySmall)
                            }
                            Text("لطفاً برنامه را نبندید. تعداد پرونده‌ها و مراحل پردازش در همین قسمت نمایش داده می‌شود.", style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    confirmButton = {}
                )
                operationMessage?.let { msg ->
                    AlertDialog(onDismissRequest = { operationMessage = null }, title = { Text("گزارش عملیات") },
                        text = { Text(msg) }, confirmButton = { TextButton(onClick = { operationMessage = null }) { Text("متوجه شدم") } })
                }
                if (attachmentDownloadBusy) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("در حال دانلود مستندات") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(attachmentDownloadText)
                                if (attachmentDownloadProgress != null) {
                                    LinearProgressIndicator(progress = { attachmentDownloadProgress!! }, modifier = Modifier.fillMaxWidth())
                                    Text("${(attachmentDownloadProgress!! * 100).toInt()}٪")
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
                if (showAboutDialog) {
                    AlertDialog(
                        onDismissRequest = { showAboutDialog = false },
                        title = { Text("درباره سامانه امام رضا (ع)") },
                        text = { Text("سامانه امام رضا (ع)\\nنسخه ۱٫۰\\nمدیریت آفلاین اطلاعات و مستندات") },
                        confirmButton = { TextButton(onClick = { showAboutDialog = false }) { Text("بستن") } }
                    )
                }
                if (showBiometricSettings) {
                    BiometricUnlockSettingsDialog(onDismiss = { showBiometricSettings = false })
                }
                if (showChangePassword) {
                    ChangeAppPasswordDialog(
                        onDismiss = { showChangePassword = false },
                        onChanged = { showChangePassword = false; operationMessage = "رمز ورود با موفقیت تغییر کرد." }
                    )
                }
                if (licenseIssuer != null && showLicenseDialog) {
                    AdminLicenseDialog(issuer = licenseIssuer, onDismiss = { showLicenseDialog = false })
                }
                if (licenseIssuer == null && (!licenseActive || showLicenseDialog)) {
                    UserActivationDialog(
                        onDismiss = { showLicenseDialog = false },
                        onActivated = {
                            licenseActive = OfflineLicenseSecurity.isActive(this@MainActivity)
                            showLicenseDialog = false
                        },
                        allowDismiss = licenseActive
                    )
                }
                if (bulkDeleteConfirm) {
                    AlertDialog(
                        onDismissRequest = { bulkDeleteConfirm = false },
                        title = { Text("تأیید حذف گروهی") },
                        text = { Text("آیا ${selectedIds.size} پرونده انتخاب‌شده از بخش «${page.label}» و پیوست‌های مرتبط حذف شوند؟ این کار برگشت‌پذیر نیست.") },
                        confirmButton = {
                            TextButton(onClick = {
                                val ids = selectedIds.toList()
                                val targetPage = page
                                bulkDeleteConfirm = false
                                lifecycleScope.launch {
                                    val ownerType = when (targetPage) {
                                        Page.PEOPLE -> "person"
                                        Page.FOREIGN -> "foreign"
                                        Page.WATCH -> "watch"
                                        Page.VIRTUAL_SPACE -> "virtual_space"
                                    }
                                    ids.forEach { id ->
                                        AttachmentManagerStore.deleteForOwner(this@MainActivity, db.attachmentDao(), ownerType, id)
                                    }
                                    when (targetPage) {
                                        Page.PEOPLE -> db.caseDao().deleteByIds(ids)
                                        Page.FOREIGN -> db.foreignRecordDao().deleteByIds(ids)
                                        Page.WATCH -> db.observationDao().deleteByIds(ids)
                                        Page.VIRTUAL_SPACE -> db.virtualSpaceDao().deleteByIds(ids)
                                    }
                                    selectedIds = emptySet()
                                    selectionMode = false
                                    operationMessage = "${ids.size} پرونده از بخش ${targetPage.label} حذف شد."
                                }
                            }) { Text("حذف قطعی") }
                        },
                        dismissButton = { TextButton(onClick = { bulkDeleteConfirm = false }) { Text("انصراف") } }
                    )
                }
                attachmentTarget?.let { (ownerType, ownerId) ->
                    AttachmentManagerDialog(
                        ownerType = ownerType,
                        ownerId = ownerId,
                        dao = db.attachmentDao(),
                        onClose = { attachmentTarget = null },
                        onExternalActivityStart = { externalPickerInProgress = true },
                        onExternalActivityFinish = { externalPickerInProgress = false }
                    )
                }
                                editingRecord?.let { (kind, recordId) ->
                    when (kind) {
                        "person" -> people.firstOrNull { it.id == recordId }?.let { r ->
                            FieldsDialog("ویرایش پرونده شخص", personFields, { editingRecord = null }, personValues(r),
                                onExternalActivityStart = { externalPickerInProgress = true },
                                onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                                val name = v["name"].orEmpty().trim()
                                if (name.isNotBlank()) lifecycleScope.launch {
                                    db.caseDao().update(r.copy(
                                        fullName=name, fatherName=v["father"].orEmpty(), nationalId=v["nid"].orEmpty(),
                                        birthDate=v["birth"].orEmpty(), occupation=v["job"].orEmpty(), gender=v["gender"].orEmpty(),
                                        education=v["education"].orEmpty(), mobile=v["mobile"].orEmpty(), relativesPhones=v["relatives"].orEmpty(),
                                        homePhone=v["homePhone"].orEmpty(), homeAddress=v["home"].orEmpty(), workAddress=v["work"].orEmpty(),
                                        arrestDate=v["eventDate"].orEmpty(), arrestTime=v["arrestTime"].orEmpty(),
                                        arrestReason=v["event"].orEmpty(), arrestLocation=v["eventPlace"].orEmpty(),
                                        evidence=v["evidence"].orEmpty(), capturingUnit=v["unit"].orEmpty(),
                                        receivingOfficer=v["receiver"].orEmpty(), facePhotoUri=v["facePhoto"].orEmpty(), notes=v["notes"].orEmpty(),
                                        vehicleKind=listOf(v["carKind"],v["motoKind"]).filterNotNull().joinToString(" / "),
                                        vehicleColor=listOf(v["carColor"],v["motoColor"]).filterNotNull().joinToString(" / "),
                                        carPlateTwoDigits=v["carPlate2"].orEmpty(), carPlateThreeDigits=v["carPlate3"].orEmpty(),
                                        carPlateLetter=v["carLetter"].orEmpty(), carPlateIranCode=v["carIran"].orEmpty(),
                                        motorcycleKind=v["motoKind"].orEmpty(), motorcycleColor=v["motoColor"].orEmpty(),
                                        motorcyclePlateIranCode=v["motoIran"].orEmpty(), motorcyclePlateNumber=v["motoPlate"].orEmpty(),
                                        vehicle=listOf(v["carKind"],v["carColor"],v["carPlate2"],v["carPlate3"],v["carLetter"],v["carIran"],v["motoKind"],v["motoColor"],v["motoIran"],v["motoPlate"]).filterNotNull().joinToString(" | "),
                                        arrestTopics=personTopicKeys.filter { v["topic:$it"] == "true" }.joinToString("|")
                                    ))
                                    draftAttachmentUris(v).forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "person", r.id, it) }
                                    editingRecord = null
                                    operationMessage = "پرونده شخص ویرایش شد."
                                }
                            }
                        }
                        "foreign" -> foreigners.firstOrNull { it.id == recordId }?.let { r ->
                            FieldsDialog("ویرایش پرونده اتباع", foreignFields, { editingRecord = null }, foreignValues(r),
                                onExternalActivityStart = { externalPickerInProgress = true },
                                onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                                val name = v["name"].orEmpty().trim()
                                if (name.isNotBlank()) lifecycleScope.launch {
                                    db.foreignRecordDao().update(r.copy(
                                        fullName=name, fatherName=v["father"].orEmpty(), uniqueId=v["uid"].orEmpty(),
                                        foreignerNumber=v["number"].orEmpty(), mobile=v["mobile"].orEmpty(),
                                        relativesMobile=v["relatives"].orEmpty(), phoneSerial1=v["serial1"].orEmpty(),
                                        phoneSerial2=v["serial2"].orEmpty(), residenceAddress=v["home"].orEmpty(),
                                        workAddress=v["work"].orEmpty(), occupation=v["job"].orEmpty(), gender=v["gender"].orEmpty(),
                                        maritalStatus=v["marital"].orEmpty(), childrenCount=v["children"].orEmpty(),
                                        legalStatus=v["legal"].orEmpty(), passportNumber=v["passport"].orEmpty(),
                                        serviceStatus=v["service"].orEmpty(), amayeshCardNumber=v["amayesh"].orEmpty(),
                                        amayeshType=v["amayeshType"].orEmpty(), familyStatus=v["family"].orEmpty(),
                                        bankCards=v["bankNotes"].orEmpty(), usedPhoneNumbers=v["usedPhones"].orEmpty(),
                                        hostFullName=v["host"].orEmpty(), hostFatherName=v["hostFather"].orEmpty(),
                                        hostNationalId=v["hostId"].orEmpty(), hostAddress=v["hostAddress"].orEmpty(),
                                        facePhotoUri=v["facePhoto"].orEmpty()
                                    ))
                                    draftAttachmentUris(v).forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "foreign", r.id, it) }
                                    editingRecord = null
                                    operationMessage = "پرونده اتباع ویرایش شد."
                                }
                            }
                        }
                        "watch" -> watches.firstOrNull { it.id == recordId }?.let { r ->
                            FieldsDialog("ویرایش مشاهده عمومی", watchFields, { editingRecord = null }, watchValues(r),
                                onExternalActivityStart = { externalPickerInProgress = true },
                                onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                                lifecycleScope.launch {
                                    db.observationDao().update(r.copy(
                                        shape=v["title"].orEmpty(), estimatedAltitude=v["altitude"].orEmpty(),
                                        lightDescription=v["light"].orEmpty(), observedPath=v["path"].orEmpty(),
                                        observationPlace=v["place"].orEmpty(), soundDescription=v["sound"].orEmpty(),
                                        latitude=v["lat"].orEmpty(), longitude=v["lon"].orEmpty(), notes=v["notes"].orEmpty()
                                    ))
                                    draftAttachmentUris(v).forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "watch", r.id, it) }
                                    editingRecord = null
                                    operationMessage = "مشاهده ویرایش شد."
                                }
                            }
                        }
                        "virtual_space" -> virtualRecords.firstOrNull { it.id == recordId }?.let { r ->
                            FieldsDialog("ویرایش اطلاعات فضای مجازی", virtualFields, { editingRecord = null }, virtualValues(r),
                                onExternalActivityStart = { externalPickerInProgress = true },
                                onExternalActivityFinish = { externalPickerInProgress = false }) { v ->
                                lifecycleScope.launch {
                                    db.virtualSpaceDao().update(r.copy(
                                        fullName=v["name"].orEmpty().trim(), mobile=v["mobile"].orEmpty().trim(),
                                        publishingPlatform=v["platform"].orEmpty().trim(), userId=v["userId"].orEmpty().trim(),
                                        topic=v["topic"].orEmpty().trim(), description=v["description"].orEmpty().trim()
                                    ))
                                    editingRecord = null
                                    operationMessage = "اطلاعات فضای مجازی ویرایش شد."
                                }
                            }
                        }
                    }
                }
                                detailsTarget?.let { (kind, recordId) ->
                    when (kind) {
                        "person" -> people.firstOrNull { it.id == recordId }?.let { r ->
                            RecordDetailsDialog("جزئیات پرونده شخص", listOf(
                                "نام و نام خانوادگی" to r.fullName, "نام پدر" to r.fatherName, "کد ملی" to r.nationalId,
                                "تاریخ تولد" to r.birthDate, "شغل" to r.occupation, "تحصیلات" to r.education,
                                "جنسیت" to r.gender, "شماره همراه" to r.mobile, "تلفن بستگان" to r.relativesPhones,
                                "تلفن منزل" to r.homePhone, "نشانی منزل" to r.homeAddress, "نشانی محل کار" to r.workAddress,
                                "تاریخ رویداد" to r.arrestDate, "ساعت رویداد" to r.arrestTime, "شرح رویداد" to r.arrestReason,
                                "محل رویداد" to r.arrestLocation, "مستندات" to r.evidence, "رده اقدام کننده" to r.capturingUnit,
                                "تحویل‌گیرنده" to r.receivingOfficer, "وسیله نقلیه" to r.vehicle,
                                "موضوعات" to r.arrestTopics, "یادداشت" to r.notes,
                                "عکس پیوست" to if (r.facePhotoUri.isNotBlank()) "ثبت شده" else "",
                                "تاریخ ثبت" to date(r.createdAt)
                            ), onClose = { detailsTarget = null }, facePhotoUri = r.facePhotoUri,
                                attachments = detailAttachments, onOpenAttachment = { item -> lifecycleScope.launch { openAttachment(this@MainActivity, item) } })
                        }
                        "foreign" -> foreigners.firstOrNull { it.id == recordId }?.let { r ->
                            RecordDetailsDialog("جزئیات پرونده اتباع", listOf(
                                "نام و نام خانوادگی" to r.fullName, "نام پدر" to r.fatherName, "شناسه یکتا" to r.uniqueId,
                                "شماره اتباع" to r.foreignerNumber, "شماره همراه" to r.mobile, "همراه بستگان" to r.relativesMobile,
                                "شناسه دستگاه اول" to r.phoneSerial1, "شناسه دستگاه دوم" to r.phoneSerial2,
                                "نشانی سکونت" to r.residenceAddress, "شغل" to r.occupation, "نشانی محل کار" to r.workAddress,
                                "جنسیت" to r.gender, "وضعیت تأهل" to r.maritalStatus, "تعداد فرزندان" to r.childrenCount,
                                "وضعیت اقامت" to r.legalStatus, "گذرنامه" to r.passportNumber, "وضعیت خدمت" to r.serviceStatus,
                                "کارت آمایش" to r.amayeshCardNumber, "نوع آمایش" to r.amayeshType,
                                "وضعیت خانوادگی" to r.familyStatus, "یادداشت بانکی" to r.bankCards,
                                "شماره‌های تماس اعلام‌شده" to r.usedPhoneNumbers, "نام میزبان" to r.hostFullName,
                                "نام پدر میزبان" to r.hostFatherName, "شناسه میزبان" to r.hostNationalId,
                                "نشانی میزبان" to r.hostAddress, "عکس پیوست" to if (r.facePhotoUri.isNotBlank()) "ثبت شده" else "",
                                "تاریخ ثبت" to date(r.createdAt)
                            ), onClose = { detailsTarget = null }, facePhotoUri = r.facePhotoUri,
                                attachments = detailAttachments, onOpenAttachment = { item -> lifecycleScope.launch { openAttachment(this@MainActivity, item) } })
                        }
                        "watch" -> watches.firstOrNull { it.id == recordId }?.let { r ->
                            RecordDetailsDialog("جزئیات مشاهده", listOf(
                                "عنوان" to r.shape, "ارتفاع تقریبی" to r.estimatedAltitude, "شرح نور و رنگ" to r.lightDescription,
                                "مسیر مشاهده" to r.observedPath, "محل مشاهده" to r.observationPlace, "شرح صدا" to r.soundDescription,
                                "عرض جغرافیایی" to r.latitude, "طول جغرافیایی" to r.longitude,
                                "رسانه پیوست" to if (r.mediaUris.isNotBlank()) "ثبت شده" else "",
                                "یادداشت" to r.notes, "تاریخ ثبت" to date(r.createdAt)
                            ), onClose = { detailsTarget = null })
                        }
                        "virtual_space" -> virtualRecords.firstOrNull { it.id == recordId }?.let { r ->
                            RecordDetailsDialog("جزئیات فضای مجازی", listOf(
                                "نام" to r.fullName, "شماره موبایل" to r.mobile, "بستر نشر" to r.publishingPlatform,
                                "شناسه کاربری" to r.userId, "موضوع" to r.topic, "توضیحات" to r.description,
                                "تاریخ ثبت" to date(r.createdAt)
                            ), onClose = { detailsTarget = null })
                        }
                    }
                }
                duplicate?.let { (new, old, docs) ->
                    AlertDialog(onDismissRequest={duplicate=null}, title={Text("احتمال ثبت تکراری")},
                        text={ Column { Text("پرونده‌های مشابه:"); old.forEach { Text(it.fullName + " — کد " + it.id + if(it.nationalId.isBlank()) "" else " — " + it.nationalId) } } },
                        confirmButton={ TextButton(onClick={ lifecycleScope.launch {
                            val newId = db.caseDao().insert(new)
                            docs.forEach { AttachmentManagerStore.addFromUri(this@MainActivity, db.attachmentDao(), "person", newId, it) }
                            duplicate=null; form=false
                        } }) { Text("ثبت جداگانه") } },
                        dismissButton={ TextButton(onClick={ duplicate=null; saveResetKey++ }) { Text("بازگشت و اصلاح") } })
                }
                }
                }
            }
        }
    }
}



@Composable private fun VirtualSpaceDialog(
    onClose: () -> Unit,
    onExternalActivityStart: () -> Unit = {},
    onExternalActivityFinish: () -> Unit = {},
    onSave: (Map<String, String>, List<Uri>) -> Unit
) {
    val context = LocalContext.current
    val values = remember { mutableStateMapOf<String, String>() }
    val attachments = remember { mutableStateListOf<Uri>() }
    var pendingCapture by remember { mutableStateOf<Pair<Uri, File>?>(null) }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        onExternalActivityFinish()
        val pending = pendingCapture
        if (success && pending != null) attachments.add(pending.first) else pending?.second?.delete()
        pendingCapture = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        onExternalActivityFinish()
        selected.forEach { uri ->
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            if (!attachments.contains(uri)) attachments.add(uri)
        }
    }
    val description = values["description"].orEmpty()
    val wordCount = description.trim().split(Regex("\\s+")).count { it.isNotBlank() }.let { if (description.isBlank()) 0 else it }
    AlertDialog(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = Color(0xFF082D25),
        onDismissRequest = onClose,
        title = { Text("ثبت اطلاعات فضای مجازی", color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 540.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = values["name"].orEmpty(),
                        onValueChange = { values["name"] = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("نام و نام خانوادگی") },
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = values["mobile"].orEmpty(),
                        onValueChange = { values["mobile"] = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("شماره موبایل") },
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = values["platform"].orEmpty(),
                        onValueChange = { values["platform"] = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("بستر نشر") },
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = values["userId"].orEmpty(),
                        onValueChange = { values["userId"] = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("شناسه کاربری یا آی‌دی") },
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = values["topic"].orEmpty(),
                        onValueChange = { values["topic"] = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("موضوع") },
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { candidate ->
                            val words = candidate.trim().split(Regex("\\s+")).count { it.isNotBlank() }.let { if (candidate.isBlank()) 0 else it }
                            if (words <= 1000) values["description"] = candidate
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("توضیحات (حداکثر ۱۰۰۰ کلمه)") },
                        minLines = 4,
                        supportingText = { Text("${wordCount} از ۱۰۰۰ کلمه") }
                    )
                }
                item {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(onClick = { onExternalActivityStart(); picker.launch(arrayOf("*/*")) }) { Text("افزودن فایل") }
                        TextButton(onClick = {
                            val directory = File(context.cacheDir, "attachments-open").apply { mkdirs() }
                            val file = File(directory, "capture-${System.nanoTime()}.jpg")
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            pendingCapture = uri to file
                            onExternalActivityStart()
                            cameraCapture.launch(uri)
                        }) { Text("عکس‌برداری") }
                        Text("${attachments.size} فایل", style = MaterialTheme.typography.bodySmall)
                    }
                }
                items(attachments) { uri ->
                    Text(uri.lastPathSegment ?: "فایل پیوست", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(values.toMap(), attachments.toList()) },
                enabled = values.values.any { it.isNotBlank() }
            ) { Text("ثبت اطلاعات") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("انصراف") } }
    )
}

@Composable
private fun RecordDetailsDialog(
    title: String,
    values: List<Pair<String, String>>,
    onClose: () -> Unit,
    facePhotoUri: String = "",
    attachments: List<AttachmentRecord> = emptyList(),
    onOpenAttachment: (AttachmentRecord) -> Unit = {}
) {
    val visible = values.filter { it.second.isNotBlank() }
    val context = LocalContext.current
    // Decrypting large attachments during composition blocks the UI thread and can
    // freeze or crash the app. Prepare only the hero image on a background dispatcher.
    val heroPhoto by produceState<Uri?>(initialValue = null, facePhotoUri, attachments) {
        value = if (facePhotoUri.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val original = Uri.parse(facePhotoUri)
                    if (original.scheme == "file") {
                        val decrypted = AttachmentFileEncryption.decryptToCache(context, original)
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", decrypted)
                    } else original
                }.getOrNull()
            }
        } else {
            val item = attachments.firstOrNull { it.mimeType.startsWith("image/") }
            item?.let {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val original = Uri.parse(it.contentUri)
                        if (original.scheme == "file") {
                            val decrypted = AttachmentFileEncryption.decryptToCache(context, original)
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", decrypted)
                        } else original
                    }.getOrNull()
                }
            }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.94f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF032D24))
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, contentDescription = "بازگشت", tint = Color(0xFFFFE6A6)) }
                Text(title, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "بستن", tint = Color(0xFFFFE6A6)) }
            }
            Divider(color = Color(0xFF286653))
            Spacer(Modifier.height(10.dp))
            if (heroPhoto != null) {
                AsyncImage(model = heroPhoto, contentDescription = "عکس پرونده",
                    modifier = Modifier.size(164.dp).clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF174C3D)),
                    contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.size(164.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF174C3D)),
                    contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, tint = Color(0xFFE6C36A), modifier = Modifier.size(88.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF073A2F)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF39745D))
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    visible.forEachIndexed { index, pair ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(pair.second, modifier = Modifier.weight(1f),
                                color = Color(0xFFF4F1E8), style = MaterialTheme.typography.bodyMedium,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Start)
                            Spacer(Modifier.width(10.dp))
                            Text(pair.first + ":", color = Color(0xFFD8C68E),
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                        if (index != visible.lastIndex) Divider(color = Color(0xFF174E3E), thickness = 0.6.dp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("مستندات و تصاویر", color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text("${attachments.size} فایل", color = Color(0xFFB7D7C8), style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.height(8.dp))
            if (attachments.isEmpty()) {
                Text("مستندی برای این پرونده ثبت نشده است.", color = Color(0xFFB7D7C8),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    lazyRowItems(attachments, key = { it.id }) { attachment ->
                        // Keep decryption and file I/O off the Compose/main thread.
                        val preview by produceState<Uri?>(initialValue = null, attachment.contentUri, attachment.mimeType) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    val original = Uri.parse(attachment.contentUri)
                                    if (original.scheme == "file") {
                                        val decrypted = AttachmentFileEncryption.decryptToCache(context, original)
                                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", decrypted)
                                    } else original
                                }.getOrNull()
                            }
                        }
                        Card(Modifier.width(112.dp).height(126.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF104B3C)),
                            shape = RoundedCornerShape(13.dp)) {
                            Column(Modifier.fillMaxSize().padding(7.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                if (attachment.mimeType.startsWith("image/") && preview != null) {
                                    AsyncImage(model = preview, contentDescription = attachment.displayName,
                                        modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop)
                                } else {
                                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        Icon(if (attachment.mimeType.contains("pdf")) Icons.Default.PictureAsPdf else Icons.Default.InsertDriveFile,
                                            contentDescription = null, tint = Color(0xFFE6C36A), modifier = Modifier.size(42.dp))
                                    }
                                }
                                Text(attachment.displayName, maxLines = 1, color = Color.White,
                                    style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = { onOpenAttachment(attachment) }) { Text("بازکردن", color = Color(0xFFFFE6A6)) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onClose, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0D684B))) { Text("بازگشت") }
            }
        }
    }
}

@Composable private fun PrivatePhotoImage(uriText: String, contentDescription: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resolved by produceState<Uri?>(initialValue = null, uriText) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val original = Uri.parse(uriText)
                if (original.scheme == "file") {
                    val decrypted = AttachmentFileEncryption.decryptToCache(context, original)
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", decrypted)
                } else original
            }.getOrNull()
        }
    }
    AsyncImage(model = resolved, contentDescription = contentDescription, modifier = modifier, contentScale = ContentScale.Crop)
}

@Composable private fun SectionAnalytics(title: String, total: Int, metrics: List<Pair<String, Int>>) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("مبنای محاسبه: تمام پرونده‌های ثبت‌شده در همین بخش", style = MaterialTheme.typography.bodySmall)
                    Text(total.toString(), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Text("کل رکوردهای این بخش")
                }
            }
        }
        items(metrics) { (label, value) ->
            Card(Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(13.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, modifier = Modifier.weight(1f))
                        Text("$value از $total", fontWeight = FontWeight.Bold)
                    }
                    if (total > 0) {
                        val ratio = (value.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 5.dp))
                        Text("${(ratio * 100).toInt()}٪", modifier = Modifier.padding(start = 13.dp, bottom = 8.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (total == 0) item { Text("برای ارائه تحلیل، ابتدا اطلاعات این بخش را ثبت کنید.") }
    }
}

private fun monthLabel(timestamp: Long): String = SimpleDateFormat("yyyy/MM", Locale.getDefault()).format(Date(timestamp))

private fun frequencyRows(title: String, values: List<String>): List<Pair<String, Int>> {
    val counts = values.map { it.trim() }.filter { it.isNotBlank() }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
    return listOf(title to values.size) + counts.map { ("  " + it.key) to it.value }
}

@Composable
private fun ShrineHeroBanner() {
    Card(
        modifier = Modifier.fillMaxWidth().height(132.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF07382D)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF947333)),
        elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
    ) {
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val gold = Color(0xFFD8B65D)
                val cx = size.width * 0.22f
                val base = size.height * 0.80f
                val radius = size.height * 0.29f
                val dome = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx - radius, base)
                    quadraticTo(cx, base - radius * 1.65f, cx + radius, base)
                    close()
                }
                drawPath(dome, Color(0xFFB88C3C))
                drawLine(gold, androidx.compose.ui.geometry.Offset(cx, base - radius * 1.55f), androidx.compose.ui.geometry.Offset(cx, base - radius * 1.95f), 3.dp.toPx())
                drawCircle(gold, 3.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, base - radius * 2.0f))
                val minaretX = size.width * 0.39f
                drawLine(gold, androidx.compose.ui.geometry.Offset(minaretX, base), androidx.compose.ui.geometry.Offset(minaretX, base - size.height * 0.65f), 3.dp.toPx())
                drawLine(gold, androidx.compose.ui.geometry.Offset(minaretX - 7.dp.toPx(), base - size.height * 0.65f), androidx.compose.ui.geometry.Offset(minaretX + 7.dp.toPx(), base - size.height * 0.65f), 2.dp.toPx())
                drawCircle(Color(0x2239C99A), size.height * 0.48f, androidx.compose.ui.geometry.Offset(size.width * 0.83f, size.height * 0.28f))
                drawLine(Color(0x5595C9AE), androidx.compose.ui.geometry.Offset(0f, base), androidx.compose.ui.geometry.Offset(size.width, base), 1.dp.toPx())
            }
            Column(
                Modifier.align(androidx.compose.ui.Alignment.CenterEnd).padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("السلام علیک", color = Color(0xFFFFE6A6), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("یا علی بن موسی‌الرضا (ع)", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("سامانه مدیریت و ثبت اطلاعات", color = Color(0xFFB9D7C8), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}


@Composable
private fun DashboardHome(
    peopleCount: Int, foreignCount: Int, watchCount: Int, virtualCount: Int,
    onOpen: (Page) -> Unit, onAnalytics: (Page) -> Unit, onSettings: () -> Unit
) {
    val total = peopleCount + foreignCount + watchCount + virtualCount
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            Modifier.fillMaxWidth().height(188.dp),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF07382D)),
            border = androidx.compose.foundation.BorderStroke(1.3.dp, Color(0xFFD8B65D)),
            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
        ) {
            Box(Modifier.fillMaxSize()) {
                Image(
                    painter = painterResource(id = R.drawable.imam_reza_shrine),
                    contentDescription = "تصویر حرم مطهر امام رضا (ع)",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(Color(0xEE03251D), Color(0x9903251D), Color(0xCC03251D))
                        )
                    )
                )
                Column(
                    Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("بسم‌الله الرحمن الرحیم", color = Color(0xFFE7C66D),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("سامانه امام رضا (ع)", color = Color(0xFFFFF1D1),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("سامانه مدیریت و ثبت اطلاعات", color = Color(0xFFE2D7B5),
                        style = MaterialTheme.typography.bodySmall)
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(Color(0xAA0A5A43)).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFFFD978), modifier = Modifier.size(15.dp))
                        Text("محیط امن و آفلاین", color = Color(0xFFFFE6A6), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0B4033)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF8F743D))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    Text("مجموع پرونده‌های ثبت‌شده", color = Color(0xFFE9DFC4), style = MaterialTheme.typography.labelMedium)
                    Text(total.toString(), color = Color(0xFFFFD978), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF155642)),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Icon(Icons.Default.FolderCopy, contentDescription = null, tint = Color(0xFFFFD978), modifier = Modifier.size(27.dp))
                }
            }
        }
        Text("بخش‌های سامانه", color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DashboardTile("ثبت مشخصات افراد","پرونده‌های اشخاص",Icons.Default.Groups,peopleCount,Modifier.weight(1f).height(150.dp)){ onOpen(Page.PEOPLE) }
            DashboardTile("ثبت مشخصات اتباع","پرونده‌های اتباع",Icons.Default.Public,foreignCount,Modifier.weight(1f).height(150.dp)){ onOpen(Page.FOREIGN) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DashboardTile("دیده‌بان","ثبت و پایش مشاهدات",Icons.Default.Visibility,watchCount,Modifier.weight(1f).height(150.dp)){ onOpen(Page.WATCH) }
            DashboardTile("فضای مجازی","ثبت و پایش محتوا",Icons.Default.Language,virtualCount,Modifier.weight(1f).height(150.dp)){ onOpen(Page.VIRTUAL_SPACE) }
        }
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF08372C)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF8F743D))
        ) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Icon(Icons.Default.Analytics, contentDescription = null, tint = Color(0xFFFFD978))
                    Spacer(Modifier.width(8.dp))
                    Text("تحلیل و آماردهی مستقل", color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DashboardSmallTile("آمار اشخاص",Icons.Default.Assessment,Modifier.weight(1f).height(76.dp)){ onAnalytics(Page.PEOPLE) }
                    DashboardSmallTile("آمار اتباع",Icons.Default.Assessment,Modifier.weight(1f).height(76.dp)){ onAnalytics(Page.FOREIGN) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DashboardSmallTile("آمار دیده‌بان",Icons.Default.Assessment,Modifier.weight(1f).height(76.dp)){ onAnalytics(Page.WATCH) }
                    DashboardSmallTile("آمار فضای مجازی",Icons.Default.Assessment,Modifier.weight(1f).height(76.dp)){ onAnalytics(Page.VIRTUAL_SPACE) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            DashboardSmallTile("تنظیمات و پشتیبان‌گیری",Icons.Default.Settings,Modifier.weight(1f).height(88.dp),onSettings)
            DashboardSmallTile("راهنما و درباره برنامه",Icons.Default.Info,Modifier.weight(1f).height(88.dp),onSettings)
        }
        Spacer(Modifier.height(8.dp))
    }
}
@Composable
private fun DashboardTile(title:String,subtitle:String,icon:ImageVector,count:Int,modifier:Modifier=Modifier,onClick:()->Unit) {
    Card(onClick=onClick,modifier=modifier,shape=RoundedCornerShape(22.dp),
        colors=CardDefaults.cardColors(containerColor=Color(0xFF07513F)),
        border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF168563)),
        elevation=CardDefaults.cardElevation(defaultElevation=3.dp)) {
        Column(Modifier.fillMaxSize().padding(10.dp),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            Icon(icon,contentDescription=null,tint=Color(0xFFFFD978),modifier=Modifier.size(38.dp))
            Spacer(Modifier.height(5.dp))
            Text(title,color=Color(0xFFFFF1D1),fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            Text(subtitle,color=Color(0xFFE2E9DC),style=MaterialTheme.typography.bodySmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            Text(count.toString(),color=Color(0xFFFFD978),style=MaterialTheme.typography.labelSmall)
        }
    }
}
@Composable
private fun DashboardSmallTile(title:String,icon:ImageVector,modifier:Modifier=Modifier,onClick:()->Unit) {
    Card(onClick=onClick,modifier=modifier,shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFF07392F)),
        border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF285D4C))) {
        Column(Modifier.fillMaxSize().padding(8.dp),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            Icon(icon,contentDescription=null,tint=Color(0xFFFFE6A6),modifier=Modifier.size(29.dp))
            Spacer(Modifier.height(4.dp))
            Text(title,color=Color(0xFFFFF1D1),fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodySmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable private fun ItemCard(
    title: String, sub: String, detail: String, selectionMode: Boolean, selected: Boolean,
    onSelect: () -> Unit, onEdit: () -> Unit, onDetails: () -> Unit,
    onAttachments: () -> Unit, facePhotoUri: String = "", onDownloadFace: () -> Unit = {}, onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resolvedFacePhoto by produceState<Uri?>(initialValue = null, facePhotoUri) {
        value = if (facePhotoUri.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                val original = Uri.parse(facePhotoUri)
                if (original.scheme == "file") {
                    val decrypted = AttachmentFileEncryption.decryptToCache(context, original)
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", decrypted)
                } else original
            }.getOrNull()
        }
    }
    Card(
        onClick = { if (selectionMode) onSelect() else onDetails() },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF103D32)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF285D4C)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            if (resolvedFacePhoto != null) {
                AsyncImage(
                    model = resolvedFacePhoto, contentDescription = "عکس چهره پرونده",
                    modifier = Modifier.size(width = 64.dp, height = 76.dp).clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    Modifier.size(width = 64.dp, height = 76.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF174F40)),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null,
                        tint = Color(0xFFD8B65D), modifier = Modifier.size(43.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier.weight(1f),
                horizontalAlignment = androidx.compose.ui.Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, fontWeight = FontWeight.Bold, color = Color(0xFFFFF3D0),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (sub.isNotBlank()) Text(sub, color = Color(0xFFE6E0CF),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
                if (detail.isNotBlank()) Text(detail, color = Color(0xFFB7D7C8),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onSelect() })
            } else {
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "عملیات پرونده",
                            tint = Color(0xFFFFE6A6))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("مشاهده پرونده") }, onClick = { menuExpanded=false; onDetails() })
                        DropdownMenuItem(text = { Text("ویرایش") }, onClick = { menuExpanded=false; onEdit() })
                        DropdownMenuItem(text = { Text("عکس و مستندات") }, onClick = { menuExpanded=false; onAttachments() })
                        if (facePhotoUri.isNotBlank()) DropdownMenuItem(text = { Text("دانلود عکس چهره") }, onClick = { menuExpanded=false; onDownloadFace() })
                        DropdownMenuItem(text = { Text("حذف پرونده") }, onClick = { menuExpanded=false; onDelete() })
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleTile(title: String, icon: ImageVector, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier.height(104.dp), shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF126046) else Color(0xFF083B2F)),
        border = androidx.compose.foundation.BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) Color(0xFFE6C36A) else Color(0xFF285B4E)),
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 5.dp else 1.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF14513E)),
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color(0xFFE6C36A), modifier = Modifier.size(27.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontWeight = FontWeight.Bold, color = Color(0xFFFFF3D0))
                Text(if (selected) "بخش فعال" else "ورود به بخش", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB7D7C8))
            }
        }
    }
}

@Composable private fun FieldsDialog(
    title: String,
    fields: List<Pair<String, String>>,
    onClose: () -> Unit,
    initialValues: Map<String, String> = emptyMap(),
    onExternalActivityStart: () -> Unit = {},
    onExternalActivityFinish: () -> Unit = {},
    saveResetKey: Int = 0,
    onSave: (Map<String, String>) -> Unit
) {
    val values= remember(title, initialValues.toList()) { mutableStateMapOf<String,String>().apply { putAll(initialValues) } }
    var saveSubmitted by remember(title, initialValues.toList(), saveResetKey) { mutableStateOf(false) }
    val context = LocalContext.current
    val attachments = remember { mutableStateListOf<Uri>() }
    var pendingCapture by remember { mutableStateOf<Pair<Uri, File>?>(null) }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        onExternalActivityFinish()
        selected.forEach { uri -> if (!attachments.contains(uri)) attachments.add(uri) }
    }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        onExternalActivityFinish()
        val pending = pendingCapture
        if (success && pending != null) attachments.add(pending.first) else pending?.second?.delete()
        pendingCapture = null
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onExternalActivityFinish()
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            values["facePhoto"] = uri.toString()
        }
    }
    AlertDialog(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = Color(0xFF082D25),
        onDismissRequest = onClose,
        title={Text(title, color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold)},
        text={
        LazyColumn(Modifier.heightIn(max=500.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            items(fields,key={it.first}) { (key,label) ->
                when {
                    key == "facePhoto" -> Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(onClick = { onExternalActivityStart(); photoPicker.launch(arrayOf("image/*")) }) {
                            Text(if (values[key].isNullOrBlank()) "انتخاب عکس" else "تغییر عکس")
                        }
                        if (!values[key].isNullOrBlank()) {
                            PrivatePhotoImage(values[key].orEmpty(), contentDescription = "پیش‌نمایش عکس چهره",
                                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                        }
                    }
                    key.startsWith("section:") -> Card(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF104A3B)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD8B65D))
                    ) {
                        Text(label, color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                    key.startsWith("topic:") -> Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF103D32)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF285D4C))
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked=values[key]=="true", onCheckedChange={values[key]=it.toString()})
                            Text(label, color = Color(0xFFF2F4E9), modifier = Modifier.weight(1f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                    }
                    else -> OutlinedTextField(value=values[key].orEmpty(),onValueChange={values[key]=it},modifier=Modifier.fillMaxWidth(),label={Text(label)},minLines=1)
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF104A3B)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD8B65D))
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("مستندات پرونده", color = Color(0xFFFFE6A6), fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onExternalActivityStart(); attachmentPicker.launch(arrayOf("*/*")) }) { Text("افزودن فایل") }
                            TextButton(onClick = {
                                val directory = File(context.cacheDir, "attachments-open").apply { mkdirs() }
                                val file = File(directory, "capture-${System.nanoTime()}.jpg")
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                pendingCapture = uri to file
                                onExternalActivityStart()
                                cameraCapture.launch(uri)
                            }) { Text("عکس‌برداری") }
                        }
                        Text("${attachments.size} مستند انتخاب شده", color = Color(0xFFD3DCCF), style = MaterialTheme.typography.bodySmall)
                        attachments.forEachIndexed { index, uri ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text(uri.lastPathSegment ?: "فایل ${index + 1}", color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                                TextButton(onClick = { attachments.remove(uri) }) { Text("حذف") }
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton={TextButton(onClick={
        if (!saveSubmitted) {
            saveSubmitted = true
            onSave(values.toMap() + ("draftAttachments" to attachments.joinToString("\\n") { it.toString() }))
        }
    }, enabled=values.values.any{it.isNotBlank()} && !saveSubmitted){Text(if (saveSubmitted) "در حال ثبت..." else "ذخیره")}},
       dismissButton={TextButton(onClick=onClose){Text("انصراف")}})
}
private fun draftAttachmentUris(values: Map<String, String>): List<Uri> = values["draftAttachments"].orEmpty()
    .split("\\n").filter { it.isNotBlank() }.map { Uri.parse(it) }

private fun date(t:Long)=SimpleDateFormat("yyyy/MM/dd HH:mm",Locale.getDefault()).format(Date(t))

private val personTopicKeys = listOf("تجمعات","سلاح و تجهیزات ممنوعه","شعارنویسی","آتش زدن بنر یا اماکن","سایر موضوعات امنیتی","مواد مخدر","مشروبات الکلی","سلاح سرد","اراذل و اوباش","سایر موضوعات")
private val virtualFields = listOf("name" to "نام و نام خانوادگی","mobile" to "شماره موبایل","platform" to "بستر نشر","userId" to "شناسه کاربری","topic" to "موضوع","description" to "توضیحات")
private fun personValues(r: CaseRecord) = mapOf(
    "name" to r.fullName, "father" to r.fatherName, "nid" to r.nationalId, "birth" to r.birthDate,
    "job" to r.occupation, "gender" to r.gender, "education" to r.education, "mobile" to r.mobile,
    "relatives" to r.relativesPhones, "homePhone" to r.homePhone, "home" to r.homeAddress, "work" to r.workAddress,
    "eventDate" to r.arrestDate, "arrestTime" to r.arrestTime, "event" to r.arrestReason, "eventPlace" to r.arrestLocation,
    "evidence" to r.evidence, "unit" to r.capturingUnit, "receiver" to r.receivingOfficer, "facePhoto" to r.facePhotoUri, "notes" to r.notes,
    "carKind" to r.vehicleKind.substringBefore(" / "),
    "carColor" to r.vehicleColor.substringBefore(" / "), "carPlate2" to r.carPlateTwoDigits,
    "carPlate3" to r.carPlateThreeDigits, "carLetter" to r.carPlateLetter, "carIran" to r.carPlateIranCode,
    "motoKind" to r.motorcycleKind, "motoColor" to r.motorcycleColor, "motoIran" to r.motorcyclePlateIranCode,
    "motoPlate" to r.motorcyclePlateNumber
) + personTopicKeys.associate { "topic:$it" to (if (r.arrestTopics.split("|").contains(it)) "true" else "false") }
private fun foreignValues(r: ForeignRecord) = mapOf(
    "name" to r.fullName, "father" to r.fatherName, "uid" to r.uniqueId, "number" to r.foreignerNumber,
    "mobile" to r.mobile, "relatives" to r.relativesMobile, "serial1" to r.phoneSerial1, "serial2" to r.phoneSerial2,
    "home" to r.residenceAddress, "work" to r.workAddress, "job" to r.occupation, "gender" to r.gender,
    "marital" to r.maritalStatus, "children" to r.childrenCount, "legal" to r.legalStatus, "passport" to r.passportNumber,
    "service" to r.serviceStatus, "amayesh" to r.amayeshCardNumber, "amayeshType" to r.amayeshType,
    "family" to r.familyStatus, "bankNotes" to r.bankCards, "usedPhones" to r.usedPhoneNumbers,
    "host" to r.hostFullName, "hostFather" to r.hostFatherName, "hostId" to r.hostNationalId, "hostAddress" to r.hostAddress,
    "facePhoto" to r.facePhotoUri
)
private fun watchValues(r: ObservationRecord) = mapOf(
    "title" to r.shape, "altitude" to r.estimatedAltitude, "light" to r.lightDescription, "path" to r.observedPath,
    "place" to r.observationPlace, "sound" to r.soundDescription, "lat" to r.latitude, "lon" to r.longitude, "notes" to r.notes
)
private fun virtualValues(r: VirtualSpaceRecord) = mapOf(
    "name" to r.fullName, "mobile" to r.mobile, "platform" to r.publishingPlatform, "userId" to r.userId,
    "topic" to r.topic, "description" to r.description
)


private val personFields=listOf("name" to "نام و نام خانوادگی *","father" to "نام پدر","nid" to "کد ملی","birth" to "تاریخ تولد","job" to "شغل","gender" to "جنسیت","education" to "تحصیلات","mobile" to "شماره همراه","relatives" to "تلفن بستگان","homePhone" to "تلفن منزل","home" to "نشانی منزل","work" to "نشانی محل کار","eventDate" to "تاریخ دستگیری","arrestTime" to "ساعت دستگیری","event" to "شرح رویداد","eventPlace" to "محل رویداد","evidence" to "شرح مستندات","unit" to "رده اقدام کننده","receiver" to "تحویل‌گیرنده",
"section:vehicle" to "وسیله نقلیه — خودرو","carKind" to "نوع خودرو","carColor" to "رنگ خودرو","carPlate2" to "دو رقم پلاک","carPlate3" to "سه رقم پلاک","carLetter" to "حرف پلاک","carIran" to "ایران (کد)",
"section:moto" to "وسیله نقلیه — موتورسیکلت","motoKind" to "نوع موتور","motoColor" to "رنگ موتور","motoIran" to "ایران (کد پلاک)","motoPlate" to "شماره پنج‌رقمی پلاک",
"section:topics" to "موضوع دستگیری — موارد قابل انتخاب",
"topic:تجمعات" to "امنیتی: تجمعات","topic:سلاح و تجهیزات ممنوعه" to "امنیتی: سلاح و تجهیزات ممنوعه","topic:شعارنویسی" to "امنیتی: شعارنویسی","topic:آتش زدن بنر یا اماکن" to "امنیتی: آتش زدن بنر یا اماکن","topic:سایر موضوعات امنیتی" to "امنیتی: سایر موضوعات امنیتی",
"topic:مواد مخدر" to "سایر: مواد مخدر","topic:مشروبات الکلی" to "سایر: مشروبات الکلی","topic:سلاح سرد" to "سایر: سلاح سرد","topic:اراذل و اوباش" to "سایر: اراذل و اوباش","topic:سایر موضوعات" to "سایر: سایر موضوعات","facePhoto" to "عکس چهره (فقط پیوست؛ بدون تشخیص هویت)","notes" to "یادداشت‌ها")
private val foreignFields=listOf("name" to "نام و نام خانوادگی *","father" to "نام پدر","uid" to "شناسه یکتا","number" to "شماره اتباع","mobile" to "شماره همراه","relatives" to "همراه بستگان","serial1" to "شناسه دستگاه اول","serial2" to "شناسه دستگاه دوم","home" to "نشانی سکونت","work" to "نشانی کار","job" to "شغل","gender" to "جنسیت","marital" to "وضعیت تأهل","children" to "تعداد فرزندان","legal" to "وضعیت اقامت","passport" to "گذرنامه","service" to "وضعیت خدمت","amayesh" to "شماره کارت آمایش","amayeshType" to "نوع کارت آمایش","family" to "وضعیت خانوادگی","bankNotes" to "یادداشت اطلاعات بانکی ارائه‌شده","usedPhones" to "شماره‌های تماس اعلام‌شده","host" to "نام میزبان","hostFather" to "نام پدر میزبان","hostId" to "شناسه میزبان","hostAddress" to "نشانی میزبان","facePhoto" to "عکس چهره (فقط پیوست؛ بدون تشخیص هویت)")
private val watchFields=listOf("title" to "عنوان مشاهده","altitude" to "ارتفاع تقریبی (در صورت اطلاع)","light" to "شرح نور و رنگ","path" to "شرح مسیر مشاهده‌شده","place" to "محل مشاهده","sound" to "شرح صدا","lat" to "عرض جغرافیایی","lon" to "طول جغرافیایی","notes" to "یادداشت")
