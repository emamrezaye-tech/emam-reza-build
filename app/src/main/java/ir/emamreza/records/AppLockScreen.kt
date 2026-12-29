package ir.emamreza.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.emamreza.records.security.AppLockManager
import ir.emamreza.records.security.PasswordSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppLockScreen(onUnlocked: () -> Unit, onBiometric: () -> Unit = {}) {
    val context = LocalContext.current
    val configured = remember { AppLockManager.isConfigured(context) }
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(
                        androidx.compose.ui.graphics.Color(0xFF041B17),
                        androidx.compose.ui.graphics.Color(0xFF0A382D),
                        androidx.compose.ui.graphics.Color(0xFF05231D)
                    )
                )
            )
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, androidx.compose.ui.Alignment.CenterVertically),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
    ) {
        androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = androidx.compose.ui.graphics.Color(0xFF0D4939),
            border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFD8B65D))
        ) {
            Text("ع", modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                color = androidx.compose.ui.graphics.Color(0xFFFFE6A6),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
        Text("سامانه امام رضا (ع)", style = MaterialTheme.typography.headlineSmall,
            color = androidx.compose.ui.graphics.Color(0xFFFFE6A6),
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(
            if (configured) "برای ورود، رمز برنامه را وارد کنید."
            else "برای شروع، رمز ترکیبی از حروف بزرگ و کوچک انگلیسی، عدد و علامت تعیین کنید."
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (configured) "رمز ورود" else "رمز جدید") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            enabled = !busy
        )
        if (!configured) {
            OutlinedTextField(
                value = confirmation,
                onValueChange = { confirmation = it; error = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("تکرار رمز") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                enabled = !busy
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (configured && AppLockManager.isBiometricEnabled(context)) {
            OutlinedButton(onClick = onBiometric, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                Text("ورود با اثر انگشت")
            }
        }
        Button(
            onClick = {
                if (!PasswordSecurity.validate(password).valid) {
                    error = PasswordSecurity.validate(password).message
                } else if (!configured && password != confirmation) {
                    error = "تکرار رمز با رمز جدید یکسان نیست."
                } else {
                    val remaining = if (configured) AppLockManager.lockoutRemainingMs(context) else 0L
                    if (remaining > 0L) {
                        error = "به دلیل تلاش‌های ناموفق، ورود موقتاً محدود شده است. ${((remaining + 999L) / 1000L)} ثانیه دیگر تلاش کنید."
                    } else {
                        val candidate = password.toCharArray()
                        password = ""
                        confirmation = ""
                        busy = true
                        scope.launch {
                            var operationError: String? = null
                            val accepted = try {
                                withContext(Dispatchers.Default) {
                                    if (configured) AppLockManager.verifyPassword(context, candidate)
                                    else AppLockManager.setPassword(context, candidate)
                                }
                            } catch (failure: Exception) {
                                operationError = failure.message ?: "بررسی امنیتی ورود ناموفق بود."
                                false
                            }
                            busy = false
                            if (accepted) onUnlocked()
                            else if (operationError != null) {
                                error = operationError
                            } else {
                                val lockedFor = AppLockManager.lockoutRemainingMs(context)
                                error = if (configured && lockedFor > 0L) {
                                    "به دلیل تلاش‌های ناموفق، ورود موقتاً محدود شد. ${((lockedFor + 999L) / 1000L)} ثانیه دیگر تلاش کنید."
                                } else if (configured) "رمز ورود صحیح نیست." else "ذخیره رمز انجام نشد؛ دوباره تلاش کنید."
                            }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        ) { Text(if (busy) "در حال بررسی…" else if (configured) "ورود به برنامه" else "ثبت رمز و ورود") }
        if (busy) CircularProgressIndicator()
        Text(
            "رمز فقط به‌صورت هش نمک‌دار ذخیره می‌شود. این قفل جایگزین رمزگذاری پایگاه داده نیست.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
internal fun ChangeAppPasswordDialog(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تغییر رمز ورود") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(current, { current = it; error = null }, label = { Text("رمز فعلی") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
                OutlinedTextField(next, { next = it; error = null }, label = { Text("رمز جدید (حروف بزرگ و کوچک، عدد و علامت)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
                OutlinedTextField(confirmation, { confirmation = it; error = null }, label = { Text("تکرار رمز جدید") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) CircularProgressIndicator()
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                when {
                    !PasswordSecurity.validate(next).valid -> error = PasswordSecurity.validate(next).message
                    next != confirmation -> error = "تکرار رمز جدید یکسان نیست."
                    else -> {
                        val currentChars = current.toCharArray()
                        val nextChars = next.toCharArray()
                        current = ""; next = ""; confirmation = ""
                        busy = true
                        scope.launch {
                            val changed = withContext(Dispatchers.Default) {
                                AppLockManager.changePassword(context, currentChars, nextChars)
                            }
                            busy = false
                            if (changed) onChanged()
                            else error = "رمز فعلی نادرست است یا ذخیره رمز جدید انجام نشد."
                        }
                    }
                }
            }) { Text("ذخیره رمز جدید") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("انصراف") } }
    )
}


@Composable
internal fun BiometricUnlockSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val available = remember {
        androidx.biometric.BiometricManager.from(context).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }
    var enabled by remember { mutableStateOf(AppLockManager.isBiometricEnabled(context)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ورود بیومتریک") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("در صورت فعال‌سازی، هنگام ورود می‌توانید به‌جای رمز از اثر انگشت یا حسگر زیستی پشتیبانی‌شده استفاده کنید. رمز اصلی همچنان فعال می‌ماند.")
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Text("فعال‌سازی ورود بیومتریک")
                    Switch(checked = enabled, onCheckedChange = { next ->
                        if (!next || available) {
                            if (AppLockManager.setBiometricEnabled(context, next)) enabled = next
                        }
                    })
                }
                if (!available) Text("در این دستگاه اثر انگشت/زیست‌سنجی قوی ثبت نشده یا در دسترس نیست.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } }
    )
}
