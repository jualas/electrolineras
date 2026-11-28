package es.jualas.electrolineras.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object ElectroColors {
    val Primary = Color(0xFF0D7EA6)
    val Available = Color(0xFF15803D)
    val AvailableBg = Color(0xFFECFDF5)
    val Busy = Color(0xFFB45309)
    val BusyBg = Color(0xFFFFFBEB)
    val Inactive = Color(0xFF991B1B)
    val InactiveBg = Color(0xFFFEF2F2)
    val Unknown = Color(0xFF475569)
    val UnknownBg = Color(0xFFF1F5F9)
    val GoogleExtra = Color(0xFF6D28D9)
    val GoogleExtraBg = Color(0xFFF5F3FF)
}

private val LightColors = lightColorScheme(
    primary = ElectroColors.Primary,
    onPrimary = Color.White,
    secondary = Color(0xFF0369A1),
    background = Color(0xFFF8FAFC),
    surface = Color.White,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF082F49),
    secondary = Color(0xFF7DD3FC),
    background = Color(0xFF0F172A),
    surface = Color(0xFF1E293B),
    surfaceVariant = Color(0xFF334155),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = Color(0xFFCBD5E1),
)

@Composable
fun ElectrolinerasTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
