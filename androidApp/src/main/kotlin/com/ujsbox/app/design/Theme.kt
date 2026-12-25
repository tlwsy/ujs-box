package com.ujsbox.app.design

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val FallbackLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF285E7A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC8E6F7),
    onPrimaryContainer = Color(0xFF062535),
    secondary = Color(0xFF476270),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCAE6F6),
    onSecondaryContainer = Color(0xFF0A202B),
    tertiary = Color(0xFF3E6560),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC1EBE4),
    onTertiaryContainer = Color(0xFF07211D),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF6F9FB),
    onBackground = Color(0xFF171C1F),
    surface = Color(0xFFF6F9FB),
    onSurface = Color(0xFF171C1F),
    surfaceVariant = Color(0xFFDCE3E8),
    onSurfaceVariant = Color(0xFF40484D),
    outline = Color(0xFF70787E),
    outlineVariant = Color(0xFFC0C8CD),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F4F7),
    surfaceContainer = Color(0xFFEAEFF2),
    surfaceContainerHigh = Color(0xFFE4E9ED),
    surfaceContainerHighest = Color(0xFFDEE4E8),
)

private val FallbackDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF93CCE9),
    onPrimary = Color(0xFF00344A),
    primaryContainer = Color(0xFF0A4A66),
    onPrimaryContainer = Color(0xFFC8E6F7),
    secondary = Color(0xFFB0CAD8),
    onSecondary = Color(0xFF1B3340),
    secondaryContainer = Color(0xFF324A58),
    onSecondaryContainer = Color(0xFFCAE6F6),
    tertiary = Color(0xFFA6CFC9),
    onTertiary = Color(0xFF113733),
    tertiaryContainer = Color(0xFF284D49),
    onTertiaryContainer = Color(0xFFC1EBE4),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF101417),
    onBackground = Color(0xFFE0E5E9),
    surface = Color(0xFF101417),
    onSurface = Color(0xFFE0E5E9),
    surfaceVariant = Color(0xFF40484D),
    onSurfaceVariant = Color(0xFFC0C8CD),
    outline = Color(0xFF8A9297),
    outlineVariant = Color(0xFF40484D),
    surfaceContainerLowest = Color(0xFF0B0F11),
    surfaceContainerLow = Color(0xFF181C1F),
    surfaceContainer = Color(0xFF1C2023),
    surfaceContainerHigh = Color(0xFF262B2E),
    surfaceContainerHighest = Color(0xFF31363A),
)

@Immutable
data class CourseTone(
    val container: Color,
    val onContainer: Color,
)

@Immutable
data class UjsSemanticColors(
    val warningContainer: Color,
    val onWarningContainer: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val examContainer: Color,
    val onExamContainer: Color,
    val currentTimeIndicator: Color,
    val courseTones: List<CourseTone>,
    val mapWater: Color,
    val mapPark: Color,
    val mapPlaceholderBackground: Color,
    val mapGridStroke: Color,
    val busLineBoxue: Color,
    val onBusLineBoxue: Color,
    val busLineQiushi: Color,
    val onBusLineQiushi: Color,
    val busLineMingde: Color,
    val onBusLineMingde: Color,
    val busRouteCasing: Color,
    val scanSurfaceBackground: Color,
    val scanSurfaceInk: Color,
    val scanCodeBackground: Color,
    val scanCodeForeground: Color,
)

private val LightSemanticColors = UjsSemanticColors(
    warningContainer = Color(0xFFFFE7C8),
    onWarningContainer = Color(0xFF432300),
    successContainer = Color(0xFFD2F0DF),
    onSuccessContainer = Color(0xFF0A3622),
    examContainer = Color(0xFFFCE2DE),
    onExamContainer = Color(0xFF4F1713),
    currentTimeIndicator = Color(0xFFC43B32),
    courseTones = listOf(
        CourseTone(Color(0xFFD9ECF8), Color(0xFF0F2D40)),
        CourseTone(Color(0xFFD7EFEA), Color(0xFF0E312B)),
        CourseTone(Color(0xFFE5E4F7), Color(0xFF201E42)),
        CourseTone(Color(0xFFF4E6D6), Color(0xFF3E260F)),
        CourseTone(Color(0xFFF6E0E6), Color(0xFF471825)),
        CourseTone(Color(0xFFE1EEDB), Color(0xFF1D3515)),
        CourseTone(Color(0xFFEFE0F4), Color(0xFF381845)),
        CourseTone(Color(0xFFDCECF0), Color(0xFF143038)),
    ),
    mapWater = Color(0xFF91C9E3),
    mapPark = Color(0xFFCDE4D1),
    mapPlaceholderBackground = Color(0xFFF1F2EA),
    mapGridStroke = Color(0xFFC6D4D8),
    busLineBoxue = Color(0xFF1A6FA8),
    onBusLineBoxue = Color(0xFFFFFFFF),
    busLineQiushi = Color(0xFF158374),
    onBusLineQiushi = Color(0xFFFFFFFF),
    busLineMingde = Color(0xFF5652A8),
    onBusLineMingde = Color(0xFFFFFFFF),
    busRouteCasing = Color(0xFFFDFEFE),
    scanSurfaceBackground = Color(0xFFFFFFFF),
    scanSurfaceInk = Color(0xFF000000),
    scanCodeBackground = Color(0xFFFFFFFF),
    scanCodeForeground = Color(0xFF000000),
)

private val DarkSemanticColors = UjsSemanticColors(
    warningContainer = Color(0xFF5A3400),
    onWarningContainer = Color(0xFFFFDDB2),
    successContainer = Color(0xFF184A32),
    onSuccessContainer = Color(0xFFC8F0D8),
    examContainer = Color(0xFF59221D),
    onExamContainer = Color(0xFFFFDAD5),
    currentTimeIndicator = Color(0xFFF07B73),
    courseTones = listOf(
        CourseTone(Color(0xFF1A3A4E), Color(0xFFD4EAF8)),
        CourseTone(Color(0xFF193C36), Color(0xFFD1EEE8)),
        CourseTone(Color(0xFF2B2A4D), Color(0xFFE1E0F8)),
        CourseTone(Color(0xFF47311B), Color(0xFFF5E3CF)),
        CourseTone(Color(0xFF4A232E), Color(0xFFF7DCE4)),
        CourseTone(Color(0xFF263B20), Color(0xFFDDF0D6)),
        CourseTone(Color(0xFF3C2247), Color(0xFFEFE0F6)),
        CourseTone(Color(0xFF1C3940), Color(0xFFD7ECF0)),
    ),
    mapWater = Color(0xFF255774),
    mapPark = Color(0xFF25493E),
    mapPlaceholderBackground = Color(0xFF162024),
    mapGridStroke = Color(0xFF29363B),
    busLineBoxue = Color(0xFF66B8EE),
    onBusLineBoxue = Color(0xFF04263C),
    busLineQiushi = Color(0xFF5CD0BE),
    onBusLineQiushi = Color(0xFF032822),
    busLineMingde = Color(0xFFA7A3F2),
    onBusLineMingde = Color(0xFF1A1748),
    busRouteCasing = Color(0xFF0E1418),
    scanSurfaceBackground = Color(0xFFFFFFFF),
    scanSurfaceInk = Color(0xFF000000),
    scanCodeBackground = Color(0xFFFFFFFF),
    scanCodeForeground = Color(0xFF000000),
)

val LocalUjsSemanticColors = staticCompositionLocalOf { LightSemanticColors }

private val UjsShapes = Shapes(
    small = UjsRadius.smallShape,
    medium = UjsRadius.cardShape,
    large = UjsRadius.sheetShape,
)

@Composable
fun UjsBoxTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FallbackDarkColorScheme
        else -> FallbackLightColorScheme
    }
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors

    CompositionLocalProvider(LocalUjsSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = UjsShapes,
            content = content,
        )
    }
}
