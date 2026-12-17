package nl.top2000.radio2skipper.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Top 2000 Non-Stop logo palette: Top 2000 Crimson Red (#D61420) -> Midnight Slate (#0D141B) -> Petrol Teal (#0D787A / #26C2C6)
val BgDark = Color(0xFF0C1319)
val BgBurgundyGlow = Color(0xFF330C12)
val BgTealGlow = Color(0xFF0B2C30)
val SurfaceDark = Color(0xFF141E26)
val SurfaceDark2 = Color(0xFF1C2A35)
val BorderDark = Color(0xFF2B3E4B)
val BorderGold = Color(0x6626C2C6) // Petrol teal highlight border matching logo gradient
val TextPrimary = Color(0xFFF6F9FB)
val TextMuted = Color(0xFF9FB4C0)
val RadioRed = Color(0xFFE30613)
val RadioRedBright = Color(0xFFFF3642)
val TopGold = Color(0xFF26C2C6) // Primary accent: vibrant Top 2000 Petrol Teal from logo
val TopGoldLight = Color(0xFF5CE1E5)
val SpotifyGreen = Color(0xFF1DB954)
val WarnAmber = Color(0xFFF59E0B)

private val Top2000BrandColors = darkColorScheme(
    primary = RadioRed,
    onPrimary = Color.White,
    secondary = TopGold,
    onSecondary = Color(0xFF061B1D),
    tertiary = SpotifyGreen,
    onTertiary = Color(0xFF07160C),
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceDark2,
    onSurfaceVariant = TextMuted,
    outline = BorderDark,
)

@Composable
fun Radio2SkipperTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Top2000BrandColors,
        content = content,
    )
}
