package com.example.guideddebloat.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design comune della suite (riferimento TrascriviLibera v1.4): stessi
 * sfondi, temi e palette in tutte le app di Davide.
 */
enum class BackgroundStyle(val label: String, val desc: String) {
    MINIMALE("Minimale Pixel", "Superfici tonali piatte Material 3 Expressive, niente animazione"),
    CERCHI("Cerchi vetro", "Cerchi colorati sfocati dietro card in vetro smerigliato"),
    TECH("Tech geometrico", "Prismi e torri geometriche traslucide con wireframe luminoso, disegno originale"),
    PS2NERD("Stile PS2 nerd", "Prismi concentrici rotanti attorno a un centro luminoso, omaggio nerd alla console (disegno originale)"),
}

enum class ThemeMode(val label: String) { SISTEMA("Sistema"), CHIARO("Chiaro"), SCURO("Scuro") }

/** Palette: DYNAMIC = Sistema (Material You). I nomi enum restano quelli
 *  storici di GuidedDebloat così le preferenze salvate si migrano senza reset. */
enum class AppPalette(val label: String, val seed: Color) {
    DYNAMIC("Sistema", Color(0xFF1769FF)), BLUE("Blu", Color(0xFF1769FF)),
    VIOLET("Viola", Color(0xFF7A4FD0)), GREEN("Verde", Color(0xFF00875A)),
    ORANGE("Arancio", Color(0xFFE65100)), PINK("Rosa", Color(0xFFC2185B)),
    MONO("Monocromo", Color(0xFF424242)),
}

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp), large = RoundedCornerShape(32.dp),
    extraLarge = RoundedCornerShape(40.dp),
)
private val ExpressiveTypography = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 27.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 14.sp),
)

private fun paletteColors(palette: AppPalette, dark: Boolean) = if (dark) darkColorScheme(
    primary = Color.White, onPrimary = Color(0xFF20242E),
    primaryContainer = palette.seed.copy(alpha = 0.75f), onPrimaryContainer = Color.White,
    secondary = Color(0xFFE6E8F2), onSecondary = Color(0xFF20242E),
    secondaryContainer = palette.seed.copy(alpha = 0.55f), onSecondaryContainer = Color.White,
    tertiary = Color(0xFFE6E8F2), tertiaryContainer = palette.seed.copy(alpha = 0.45f),
    onTertiaryContainer = Color.White,
    background = Color(0xFF11131C), surface = Color(0xFF11131C),
    onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFFD7DAE6),
    surfaceContainerLow = Color(0xFF1D202B), surfaceContainer = Color(0xFF262A38),
) else lightColorScheme(
    primary = palette.seed, onPrimary = Color.White,
    primaryContainer = palette.seed.copy(alpha = 0.16f), onPrimaryContainer = Color(0xFF141824),
    secondary = palette.seed.copy(alpha = 0.85f), onSecondary = Color.White,
    secondaryContainer = palette.seed.copy(alpha = 0.13f), onSecondaryContainer = Color(0xFF141824),
    tertiary = palette.seed.copy(alpha = 0.7f), onTertiary = Color.White,
    tertiaryContainer = palette.seed.copy(alpha = 0.11f), onTertiaryContainer = Color(0xFF141824),
    background = Color(0xFFF7F7FC), surface = Color(0xFFF7F7FC),
    onBackground = Color(0xFF141824), onSurface = Color(0xFF141824), onSurfaceVariant = Color(0xFF454B5E),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFEFF0F7),
)

/**
 * Tema Material 3 Expressive comune alla suite.
 * - Palette "Sistema" = dynamic color Material You (Android 12+), fallback Blu.
 * - Sfondo Minimale: superfici tonali opache.
 * - Cerchi/Tech/PS2: card in vetro smerigliato leggibile, intensità regolabile.
 */
@Composable
fun GuidedDebloatTheme(
    background: BackgroundStyle = BackgroundStyle.CERCHI,
    themeMode: ThemeMode = ThemeMode.SISTEMA,
    palette: AppPalette = AppPalette.DYNAMIC,
    glassIntensity: Float = 0.85f,
    content: @Composable () -> Unit,
) {
    val dark = isDarkTheme(themeMode)
    val context = LocalContext.current
    val base = when {
        palette == AppPalette.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> paletteColors(palette, dark)
    }
    val colors = if (background == BackgroundStyle.MINIMALE) {
        // Piatto tonale: niente trasparenze, contrasto pieno.
        base.copy(
            surfaceContainerLowest = base.surfaceContainerLow,
            surfaceContainerLow = base.surfaceContainerLow,
            surfaceContainer = base.surfaceContainer,
        )
    } else {
        // Vetro: alpha delle card da 1.0 (opaco) a ~0.55 (vetro massimo leggibile).
        val a = 1f - glassIntensity.coerceIn(0f, 1f) * 0.45f
        val card = if (dark) Color.Black else Color.White
        base.copy(
            background = Color.Transparent, surface = Color.Transparent,
            onBackground = if (dark) Color.White else Color(0xFF10131D),
            onSurface = if (dark) Color.White else Color(0xFF10131D),
            onSurfaceVariant = if (dark) Color(0xFFE2E5F0) else Color(0xFF343A4D),
            surfaceVariant = card.copy(alpha = (a - 0.15f).coerceIn(0.4f, 1f)),
            surfaceContainerLowest = card.copy(alpha = (a - 0.08f).coerceIn(0.45f, 1f)),
            surfaceContainerLow = card.copy(alpha = (a - 0.04f).coerceIn(0.5f, 1f)),
            surfaceContainer = card.copy(alpha = a),
            surfaceContainerHigh = card.copy(alpha = (a + 0.05f).coerceIn(0.5f, 1f)),
            surfaceContainerHighest = card.copy(alpha = (a + 0.08f).coerceIn(0.5f, 1f)),
            primaryContainer = if (dark) base.primaryContainer.copy(alpha = 0.72f)
                else Color.White.copy(alpha = (a + 0.02f).coerceIn(0.55f, 1f)),
            onPrimaryContainer = if (dark) Color.White else Color(0xFF10131D),
            secondaryContainer = if (dark) base.secondaryContainer.copy(alpha = 0.68f)
                else Color.White.copy(alpha = a),
            onSecondaryContainer = if (dark) Color.White else Color(0xFF10131D),
            tertiaryContainer = if (dark) base.tertiaryContainer.copy(alpha = 0.68f)
                else Color.White.copy(alpha = a),
            onTertiaryContainer = if (dark) Color.White else Color(0xFF10131D),
            outline = if (dark) Color.White.copy(alpha = 0.50f) else Color.Black.copy(alpha = 0.30f),
            outlineVariant = if (dark) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.65f),
        )
    }
    MaterialTheme(colorScheme = colors, typography = ExpressiveTypography, shapes = ExpressiveShapes, content = content)
}

@Composable
fun isDarkTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SISTEMA -> isSystemInDarkTheme()
    ThemeMode.CHIARO -> false
    ThemeMode.SCURO -> true
}
