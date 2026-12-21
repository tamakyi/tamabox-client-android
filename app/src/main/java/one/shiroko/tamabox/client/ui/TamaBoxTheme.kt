package one.shiroko.tamabox.client.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0E6FD0),
    secondary = Color(0xFF0E6FD0),
    background = Color(0xFFF7F8FA),
    surface = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5C8DFF),
    secondary = Color(0xFF5C8DFF),
    background = Color(0xFF1A1D23),
    surface = Color(0xFF242830),
)

/** 与站点 base.css 令牌同一套主色（亮 #0E6FD0 / 暗 #5C8DFF）。 */
@Composable
fun TamaBoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
