package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class SyntaxPalette(
    val editorBg: Color,
    val gutterBg: Color,
    val activeLineBg: Color,
    val errorLineBg: Color,
    val defaultText: Color,
    val lineNumber: Color,
    val activeLineNumber: Color,
    val keyword: Color,
    val builtin: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val constant: Color,
    val definition: Color,
    val decorator: Color,
    val operator: Color,
    val interpolation: Color,
    val bracketMatchBg: Color,
    val consoleBg: Color,
    val stdout: Color,
    val stderr: Color,
    val systemInfo: Color,
    val border: Color
)

val DarkSyntaxPalette = SyntaxPalette(
    editorBg = Color(0xFF0D1117),
    gutterBg = Color(0xFF0A0E14),
    activeLineBg = Color(0xFF161E2E),
    errorLineBg = Color(0x33EF4444),
    defaultText = Color(0xFFE6EDF3),
    lineNumber = Color(0xFF56637A),
    activeLineNumber = Color(0xFF38BDF8),
    keyword = Color(0xFFFF7B72),
    builtin = Color(0xFF79C0FF),
    string = Color(0xFFA5D6FF),
    number = Color(0xFFFBBF24),
    comment = Color(0xFF6E7B8F),
    constant = Color(0xFF79C0FF),
    definition = Color(0xFFD2A8FF),
    decorator = Color(0xFFFFA657),
    operator = Color(0xFF93C5FD),
    interpolation = Color(0xFF34D399),
    bracketMatchBg = Color(0x4438BDF8),
    consoleBg = Color(0xFF080B10),
    stdout = Color(0xFFE6EDF3),
    stderr = Color(0xFFF87171),
    systemInfo = Color(0xFF34D399),
    border = Color(0xFF242E42)
)

val LightSyntaxPalette = SyntaxPalette(
    editorBg = Color(0xFFFFFFFF),
    gutterBg = Color(0xFFF8FAFC),
    activeLineBg = Color(0xFFF1F5F9),
    errorLineBg = Color(0x22EF4444),
    defaultText = Color(0xFF1E293B),
    lineNumber = Color(0xFF94A3B8),
    activeLineNumber = Color(0xFF0284C7),
    keyword = Color(0xFFCF222E),
    builtin = Color(0xFF0550AE),
    string = Color(0xFF0A3069),
    number = Color(0xFFB45309),
    comment = Color(0xFF64748B),
    constant = Color(0xFF0550AE),
    definition = Color(0xFF8250DF),
    decorator = Color(0xFFBC4C00),
    operator = Color(0xFF0284C7),
    interpolation = Color(0xFF047857),
    bracketMatchBg = Color(0x330284C7),
    consoleBg = Color(0xFFF8FAFC),
    stdout = Color(0xFF0F172A),
    stderr = Color(0xFFDC2626),
    systemInfo = Color(0xFF059669),
    border = Color(0xFFE2E8F0)
)

val LocalSyntaxPalette = staticCompositionLocalOf { DarkSyntaxPalette }

private val DarkColorScheme = darkColorScheme(
    primary = PyCyan,
    onPrimary = Color(0xFF041E2B),
    primaryContainer = PyCyanContainer,
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = PyAmber,
    onSecondary = Color(0xFF2B1800),
    secondaryContainer = PyAmberContainer,
    onSecondaryContainer = Color(0xFFFEF3C7),
    tertiary = PyEmerald,
    background = ObsidianBg,
    onBackground = ObsidianTextPrimary,
    surface = ObsidianSurface,
    onSurface = ObsidianTextPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = ObsidianTextSecondary,
    surfaceContainerHigh = ObsidianElevated,
    outline = ObsidianBorder,
    error = PyCoral
)

private val LightColorScheme = lightColorScheme(
    primary = PyBlueDark,
    onPrimary = Color.White,
    primaryContainer = PyBlueContainerLight,
    onPrimaryContainer = Color(0xFF082F49),
    secondary = PyAmberDark,
    onSecondary = Color.White,
    secondaryContainer = PyAmberContainerLight,
    onSecondaryContainer = Color(0xFF451A03),
    tertiary = Color(0xFF059669),
    background = PaperBg,
    onBackground = PaperTextPrimary,
    surface = PaperSurface,
    onSurface = PaperTextPrimary,
    surfaceVariant = PaperSurfaceVariant,
    onSurfaceVariant = PaperTextSecondary,
    surfaceContainerHigh = PaperElevated,
    outline = PaperBorder,
    error = Color(0xFFDC2626)
)

@Composable
fun PyPocketTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val syntaxPalette = if (darkTheme) DarkSyntaxPalette else LightSyntaxPalette

    CompositionLocalProvider(LocalSyntaxPalette provides syntaxPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
