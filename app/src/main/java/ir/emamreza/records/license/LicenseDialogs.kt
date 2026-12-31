package ir.emamreza.records.license

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import ir.emamreza.records.security.OfflineLicenseSecurity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminLicenseDialog(issuer: LicenseIssuer, onDismiss: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var deviceId by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("365") }
    var sequence by remember { mutableStateOf("1") }
    var currentExpiry by remember { mutableStateOf("") }
    var generatedCode by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var showUsers by remember { mutableStateOf(false) }
    var refreshUsers by remember { mutableStateOf(0) }
    var userSearch by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    if (showUsers) {
        LicenseUsersDialog(issuer = issuer, refreshKey = refreshUsers, query = userSearch,
            onQueryChange = { userSearch = it }, onBack = { showUsers = false })
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("مرکز صدور مجوز آفلاین") },
            text = {
                Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("تعداد کل مجوزهای صادرشده: " + issuer.registeredCount().toString())
                    TextButton(onClick = { showUsers = true }) { Text("مدیریت کاربران و تعداد کدهای صادرشده") }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("اثر انگشت: " + issuer.fingerprint(), modifier = Modifier.weight(1f))
                        TextButton(onClick = { clipboard.setText(AnnotatedString(issuer.fingerprint())) }) { Text("کپی") }
                    }
                    OutlinedTextField(
                        value = issuer.publicKeyBase64(), onValueChange = {}, modifier = Modifier.fillMaxWidth(),
                        label = { Text("کلید عمومی برای تحویل به کاربران") }, readOnly = true, minLines = 2
                    )
                    TextButton(onClick = { clipboard.setText(AnnotatedString(issuer.publicKeyBase64())) }) {
                        Text("کپی کلید عمومی")
                    }
                    OutlinedTextField(username, { username = it.trim() }, Modifier.fillMaxWidth(),
                        label = { Text("نام کاربری") }, singleLine = true)
                    OutlinedTextField(deviceId, { deviceId = it.trim() }, Modifier.fillMaxWidth(),
                        label = { Text("شناسه دستگاه کاربر") }, singleLine = true)
                    OutlinedTextField(days, { days = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(),
                        label = { Text("مدت اعتبار به روز") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(sequence, { sequence = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(),
                        label = { Text("شماره مجوز (تمدید: یک عدد بیشتر)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(currentExpiry, { currentExpiry = it }, Modifier.fillMaxWidth(),
                        label = { Text("پایان اعتبار فعلی برای تمدید (اختیاری: yyyy/MM/dd)") }, singleLine = true)
                    if (generatedCode.isNotBlank()) {
                        OutlinedTextField(generatedCode, {}, Modifier.fillMaxWidth(),
                            label = { Text("کد امضاشده؛ آن را به کاربر بدهید") }, readOnly = true, minLines = 3)
                        TextButton(onClick = { clipboard.setText(AnnotatedString(generatedCode)) }) {
                            Text("کپی کد صادرشده")
                        }
                    }
                    if (message.isNotBlank()) Text(message)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val duration = days.toLong()
                        require(duration in 1..3650) { "مدت اعتبار باید بین ۱ تا ۳۶۵۰ روز باشد." }
                        val base = if (currentExpiry.isBlank()) System.currentTimeMillis() else {
                            SimpleDateFormat("yyyy/MM/dd", Locale.US).apply { isLenient = false }.parse(currentExpiry)?.time
                                ?: throw IllegalArgumentException("تاریخ فعلی را به شکل yyyy/MM/dd وارد کنید.")
                        }
                        val expiry = Math.addExact(maxOf(System.currentTimeMillis(), base), Math.multiplyExact(duration, 86_400_000L))
                        generatedCode = issuer.issueCode(username.trim(), deviceId.trim(), expiry, sequence.toLong())
                        message = "کد با موفقیت صادر شد. آن را همراه کلید عمومی و اثر انگشت به کاربر تحویل دهید."
                        refreshUsers++
                    } catch (e: Exception) {
                        message = e.message ?: "صدور کد ناموفق بود."
                    }
                }) { Text("تولید کد") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } }
        )
    }
}

@Composable
private fun LicenseUsersDialog(
    issuer: LicenseIssuer,
    refreshKey: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit
) {
    val users = remember(refreshKey, query) { issuer.userSummaries(query, 500) }
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text("مدیریت کاربران و سوابق صدور") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("جست‌وجوی نام کاربری و مشاهده تعداد کل کدهای صادرشده برای هر کاربر:")
                OutlinedTextField(query, onQueryChange, Modifier.fillMaxWidth(),
                    label = { Text("جست‌وجوی نام کاربری") }, singleLine = true)
                if (users.isEmpty()) Text("هنوز سابقه‌ای برای نمایش وجود ندارد.")
                users.forEach { user ->
                    var expanded by remember(user.username) { mutableStateOf(false) }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0B4033)),
                        border = BorderStroke(1.dp, Color(0xFFD8B65D))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("نام کاربری: " + user.username,
                                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                                color = Color(0xFFFFD978),
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text("تعداد کل کدهای صادرشده: " + user.issuedCount)
                            Text("آخرین تاریخ صدور: " + if (user.lastIssuedAt > 0) dateFormat.format(Date(user.lastIssuedAt)) else "نامشخص")
                            Text("چرخه آخرین صدور: " + user.lastCycle)
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "بستن تاریخچه صدورها" else "مشاهده تاریخچه همه صدورها")
                            }
                            if (expanded) {
                                issuer.issueHistory(user.username, 500).forEach { issue ->
                                    Text(
                                        "مجوز شماره ${issue.sequence} | صدور: ${dateFormat.format(Date(issue.issuedAt))} | انقضا: ${dateFormat.format(Date(issue.expiresAt))}",
                                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onBack) { Text("بازگشت") } }
    )
}

@Composable
fun UserActivationDialog(
    onDismiss: () -> Unit,
    onActivated: () -> Unit,
    allowDismiss: Boolean
) {
    val context = LocalContext.current
    val trustedKey = remember { OfflineLicenseSecurity.trustedPublicKey(context) }
    val deviceId = remember { OfflineLicenseSecurity.installationId(context) }
    var publicKey by remember { mutableStateOf(trustedKey.orEmpty()) }
    var fingerprint by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = { if (allowDismiss) onDismiss() },
        title = { Text("فعال‌سازی آفلاین سامانه") },
        text = {
            Column(Modifier.heightIn(max = 500.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("شناسه دستگاه شما؛ این شناسه را برای ادمین بفرستید:")
                OutlinedTextField(deviceId, {}, Modifier.fillMaxWidth(), readOnly = true, label = { Text("شناسه دستگاه") })
                TextButton(onClick = { clipboard.setText(AnnotatedString(deviceId)) }) { Text("کپی شناسه دستگاه") }
                if (trustedKey.isNullOrBlank()) {
                    Text("کلید عمومی و اثر انگشت را از ادمین دریافت کنید. اثر انگشت را جداگانه با ادمین تطبیق دهید.")
                    OutlinedTextField(publicKey, { publicKey = it }, Modifier.fillMaxWidth(),
                        label = { Text("کلید عمومی مدیر") }, minLines = 2)
                    OutlinedTextField(fingerprint, { fingerprint = it }, Modifier.fillMaxWidth(),
                        label = { Text("اثر انگشت کلید عمومی") }, minLines = 1)
                } else {
                    Text("کلید عمومی مدیر قبلاً ثبت و قفل شده است. برای تمدید فقط کد جدید را وارد کنید.")
                }
                OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(),
                    label = { Text("کد فعال‌سازی یا تمدید") }, minLines = 3)
                if (message.isNotBlank()) Text(message)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    code.isBlank() -> message = "کد فعال‌سازی را وارد کنید."
                    trustedKey.isNullOrBlank() && publicKey.isBlank() -> message = "کلید عمومی مدیر را وارد کنید."
                    trustedKey.isNullOrBlank() && fingerprint.isBlank() -> message = "اثر انگشت کلید عمومی را وارد کنید."
                    else -> {
                        val result = OfflineLicenseSecurity.activate(
                            context, code,
                            if (trustedKey.isNullOrBlank()) publicKey else null,
                            if (trustedKey.isNullOrBlank()) fingerprint else null
                        )
                        if (result != null) onActivated()
                        else message = "فعال‌سازی انجام نشد. کلید و اثر انگشت را با ادمین تطبیق دهید و مطمئن شوید کد برای همین شناسه دستگاه و با شماره مجوز جدید صادر شده و منقضی نیست."
                    }
                }
            }) { Text("بررسی و فعال‌سازی") }
        },
        dismissButton = {
            if (allowDismiss) TextButton(onClick = onDismiss) { Text("بستن") }
        }
    )
}
