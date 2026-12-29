package ir.emamreza.records

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val JadePalette = darkColorScheme(
    primary = Color(0xFFE6C36A),
    onPrimary = Color(0xFF102C25),
    primaryContainer = Color(0xFF8C6B2B),
    onPrimaryContainer = Color(0xFFFFF3D0),
    secondary = Color(0xFF39C99A),
    onSecondary = Color(0xFF06271E),
    secondaryContainer = Color(0xFF075640),
    onSecondaryContainer = Color(0xFFD5F8E9),
    tertiary = Color(0xFFD6B65C),
    background = Color(0xFF061F1B),
    onBackground = Color(0xFFF5F0E4),
    surface = Color(0xFF0B352D),
    onSurface = Color(0xFFF5F0E4),
    surfaceVariant = Color(0xFF12483D),
    onSurfaceVariant = Color(0xFFD8E8DE),
    outline = Color(0xFF47796A),
    outlineVariant = Color(0xFF285B4E),
    error = Color(0xFFE97878)
)

private val JadeShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun EmamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = JadePalette,
        shapes = JadeShapes,
        typography = Typography(),
        content = content
    )
}
