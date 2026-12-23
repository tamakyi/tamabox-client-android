package one.shiroko.tamabox.client.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 与站点 / 桌面端一致的编辑式视觉语言：暖白纸面、墨色文字、细线分隔、少量主色点缀。
private val LightColors = lightColorScheme(
    primary = Color(0xFF0E6FD0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF083A70),
    inversePrimary = Color(0xFF9BC5FF),
    secondary = Color(0xFF54627A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EDF5),
    onSecondaryContainer = Color(0xFF2A3546),
    tertiary = Color(0xFF8A5A2B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E3D1),
    onTertiaryContainer = Color(0xFF42280D),
    background = Color(0xFFF6F4EF),
    onBackground = Color(0xFF1E1F22),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1E1F22),
    surfaceVariant = Color(0xFFEFECE5),
    onSurfaceVariant = Color(0xFF64676E),
    surfaceTint = Color(0xFF0E6FD0),
    inverseSurface = Color(0xFF2E3035),
    inverseOnSurface = Color(0xFFF2F0EB),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFE2DF),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF8D8F95),
    outlineVariant = Color(0xFFDCD8CF),
    scrim = Color(0xFF000000),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFDFCF9),
    surfaceContainer = Color(0xFFF1EFE9),
    surfaceContainerHigh = Color(0xFFEBE8E1),
    surfaceContainerHighest = Color(0xFFE5E2DB),
    surfaceDim = Color(0xFFE0DDD6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB6FF),
    onPrimary = Color(0xFF062B58),
    primaryContainer = Color(0xFF1D3E66),
    onPrimaryContainer = Color(0xFFD7E6FF),
    inversePrimary = Color(0xFF0E6FD0),
    secondary = Color(0xFFB4C2D9),
    onSecondary = Color(0xFF1F2A3A),
    secondaryContainer = Color(0xFF2A3444),
    onSecondaryContainer = Color(0xFFDCE5F5),
    tertiary = Color(0xFFE8BE94),
    onTertiary = Color(0xFF4A2C0C),
    tertiaryContainer = Color(0xFF4A3521),
    onTertiaryContainer = Color(0xFFFFE3C8),
    background = Color(0xFF121418),
    onBackground = Color(0xFFE8EAEF),
    surface = Color(0xFF1A1D23),
    onSurface = Color(0xFFE8EAEF),
    surfaceVariant = Color(0xFF252A32),
    onSurfaceVariant = Color(0xFFA8B0BD),
    surfaceTint = Color(0xFF8AB6FF),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF2B2D31),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8A929E),
    outlineVariant = Color(0xFF363D48),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF31353D),
    surfaceContainerLowest = Color(0xFF0E1014),
    surfaceContainerLow = Color(0xFF171A20),
    surfaceContainer = Color(0xFF1D2128),
    surfaceContainerHigh = Color(0xFF242830),
    surfaceContainerHighest = Color(0xFF2B3038),
    surfaceDim = Color(0xFF121418),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        bodyLarge = t.bodyLarge.copy(fontSize = 15.sp, lineHeight = 23.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
        bodySmall = t.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
        labelLarge = t.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        labelMedium = t.labelMedium.copy(fontSize = 12.sp),
        labelSmall = t.labelSmall.copy(fontSize = 11.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun TamaBoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
