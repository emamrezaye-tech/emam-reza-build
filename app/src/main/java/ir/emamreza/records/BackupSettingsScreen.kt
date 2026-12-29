package ir.emamreza.records

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ir.emamreza.records.backup.BackupScope

@Composable
internal fun BackupSettingsScreen(
    onBackup: (BackupScope) -> Unit,
    onRestore: () -> Unit,
    onExport: (BackupScope) -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit
) {
    val jade = Color(0xFF07372D)
    val gold = Color(0xFFE7C66D)
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF031C17), Color(0xFF064333), Color(0xFF031D18))))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Spacer(Modifier.height(2.dp))
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF07503F),
            border = BorderStroke(2.dp, Color(0xFF48D5B1))
        ) {
            Icon(Icons.Default.Security, null, tint = Color(0xFF9FFFE0), modifier = Modifier.padding(18.dp).size(48.dp))
        }
        Text("انتخاب نوع پشتیبان‌گیری", color = gold, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
        BackupSettingsItem("پشتیبان اشخاص", "فقط اطلاعات و مستندات بخش اشخاص", Icons.Default.Backup, { onBackup(BackupScope.PEOPLE) }, jade, gold)
        BackupSettingsItem("پشتیبان اتباع", "فقط اطلاعات و مستندات بخش اتباع", Icons.Default.Backup, { onBackup(BackupScope.FOREIGN) }, jade, gold)
        BackupSettingsItem("پشتیبان دیده‌بان", "فقط اطلاعات و مستندات بخش دیده‌بان", Icons.Default.Backup, { onBackup(BackupScope.WATCH) }, jade, gold)
        BackupSettingsItem("پشتیبان فضای مجازی", "فقط اطلاعات و مستندات بخش فضای مجازی", Icons.Default.Backup, { onBackup(BackupScope.VIRTUAL_SPACE) }, jade, gold)
        BackupSettingsItem("پشتیبان همه بخش‌ها", "یک فایل رمزگذاری‌شده از تمام بخش‌ها", Icons.Default.Backup, { onBackup(BackupScope.ALL) }, jade, gold)
        BackupSettingsItem("بازگردانی اطلاعات", "از فایل پشتیبان", Icons.Default.Restore, onRestore, jade, gold)
        Text("انتخاب نوع خروجی اطلاعات", color = gold, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
        BackupSettingsItem("خروجی اشخاص", "گزارش فقط از پرونده‌های اشخاص", Icons.Default.Description, { onExport(BackupScope.PEOPLE) }, jade, gold)
        BackupSettingsItem("خروجی اتباع", "گزارش فقط از پرونده‌های اتباع", Icons.Default.Description, { onExport(BackupScope.FOREIGN) }, jade, gold)
        BackupSettingsItem("خروجی دیده‌بان", "گزارش فقط از پرونده‌های دیده‌بان", Icons.Default.Description, { onExport(BackupScope.WATCH) }, jade, gold)
        BackupSettingsItem("خروجی فضای مجازی", "گزارش فقط از پرونده‌های فضای مجازی", Icons.Default.Description, { onExport(BackupScope.VIRTUAL_SPACE) }, jade, gold)
        BackupSettingsItem("خروجی همه بخش‌ها", "گزارش یکپارچه از تمام بخش‌ها", Icons.Default.Description, { onExport(BackupScope.ALL) }, jade, gold)
        BackupSettingsItem("تنظیمات برنامه", "تنظیمات عمومی و امنیتی", Icons.Default.Settings, onSettings, jade, gold)
        BackupSettingsItem("درباره برنامه", "نسخه برنامه", Icons.Default.Info, onAbout, jade, gold)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(78.dp), contentAlignment = Alignment.BottomCenter) {
            Text("السلام علیک یا علی بن موسی الرضا (ع)", color = gold, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun BackupSettingsItem(
    title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit, jade: Color, gold: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(17.dp),
        color = jade.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, Color(0xFF236A53))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = gold, modifier = Modifier.size(27.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold)
                Text(subtitle, color = Color(0xFFD3DCCF), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        }
    }
}
