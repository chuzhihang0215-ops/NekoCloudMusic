package top.aryun.cloudmusic.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Apple iOS 26 液态玻璃（Liquid Glass）风格配色与玻璃质感工具。 */
val IosBlue = Color(0xFF007AFF)
val IosBlueDark = Color(0xFF0A84FF)
val IosGreen = Color(0xFF34C759)
val IosOffTrackLight = Color(0x3D787880)
val IosOffTrackDark = Color(0xFF39393D)

// 半透明表面色：叠在渐变背景上呈现磨砂玻璃质感
val LiquidGlassLightSurface = Color(0xFAF6FAFF) // 约 78% 不透明度的白玻璃
val LiquidGlassDarkSurface = Color(0xF522283A)   // 约 65% 不透明度的深色玻璃
val LiquidGlassLightHigh = Color(0xF5FFFFFF)
val LiquidGlassDarkHigh = Color(0xF2222226)

val LiquidGlassLightColors = lightColorScheme(
    primary = IosBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0x1F007AFF),
    onPrimaryContainer = Color(0xFF004FBE),
    secondary = Color(0xFF5B6270),
    onSecondary = Color.White,
    secondaryContainer = Color(0xA0E9ECF2),
    onSecondaryContainer = Color(0xFF1C1E24),
    tertiary = IosGreen,
    background = Color(0xFFF2F5FA),
    onBackground = Color(0xFF111114),
    surface = LiquidGlassLightSurface,
    onSurface = Color(0xFF111114),
    surfaceVariant = Color(0xB3F2F4F8),
    onSurfaceVariant = Color(0xFF5B6270),
    surfaceContainerLowest = Color(0xD9FFFFFF),
    surfaceContainerLow = LiquidGlassLightSurface,
    surfaceContainer = LiquidGlassLightSurface,
    surfaceContainerHigh = LiquidGlassLightHigh,
    surfaceContainerHighest = Color(0xB8EEF1F6),
    outline = Color(0x33FFFFFF),
    outlineVariant = Color(0x1A000000),
    error = Color(0xFFFF3B30),
    onError = Color.White,
)

val LiquidGlassDarkColors = darkColorScheme(
    primary = IosBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0x2E0A84FF),
    onPrimaryContainer = Color(0xFFDAE8FF),
    secondary = Color(0xFFB4B9C4),
    onSecondary = Color(0xFF1B1D22),
    secondaryContainer = Color(0x8F2A2D34),
    onSecondaryContainer = Color(0xFFECEDF2),
    tertiary = IosGreen,
    background = Color(0xFF0D111A),
    onBackground = Color(0xFFF5F5F7),
    surface = LiquidGlassDarkSurface,
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0x8C2C2E35),
    onSurfaceVariant = Color(0xFFA6ABB6),
    surfaceContainerLowest = Color(0x99202024),
    surfaceContainerLow = LiquidGlassDarkSurface,
    surfaceContainer = LiquidGlassDarkSurface,
    surfaceContainerHigh = LiquidGlassDarkHigh,
    surfaceContainerHighest = Color(0x8C383B44),
    outline = Color(0x33FFFFFF),
    outlineVariant = Color(0x22FFFFFF),
    error = Color(0xFFFF453A),
    onError = Color.White,
)

val liquidGlassShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

val liquidGlassTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 42.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 38.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
)

/** 液态玻璃底层的极光柔彩渐变背景：给半透明玻璃表面提供色彩折射层次。 */
fun liquidGlassBackdropBrush(dark: Boolean): Brush =
    if (dark) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF0C1224),
                Color(0xFF14223D),
                Color(0xFF1A1D3B),
                Color(0xFF0F2230),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFFDCEBFF),
                Color(0xFFEBE4FF),
                Color(0xFFE3F6F2),
                Color(0xFFFFEDE3),
            ),
        )
    }

/** 玻璃边缘高光描边：模拟液态玻璃顶亮底柔的折射边沿。 */
fun liquidGlassBorderBrush(dark: Boolean): Brush =
    Brush.linearGradient(
        colors = if (dark) {
            listOf(
                Color.White.copy(alpha = 0.52f),
                Color(0xFF64B5FF).copy(alpha = 0.28f),
                Color(0xFFD1B8FF).copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.36f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.98f),
                Color(0xFF6EC1FF).copy(alpha = 0.58f),
                Color(0xFFC5B5FF).copy(alpha = 0.45f),
                Color.White.copy(alpha = 0.88f),
            )
        },
    )

@Composable
fun liquidGlassBorderBrushNow(): Brush = liquidGlassBorderBrush(AppTheme.isDark())


/** 液态玻璃卡片表层高光渐变：比普通半透明白更清透，底层极光色能透上来。 */
fun liquidGlassCardBrush(dark: Boolean): Brush =
    if (dark) {
        Brush.verticalGradient(
            listOf(Color(0x7A2A2D36), Color(0x4D23262F)),
        )
    } else {
        Brush.verticalGradient(
            listOf(Color(0xB8FFFFFF), Color(0x7AFFFFFF)),
        )
    }
