package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class AppTokens(
    val bgBase: Color = BgBase,
    val surfaceElevated: Color = SurfaceElevated,
    val surfaceSecondary: Color = SurfaceSecondary,
    val borderSubtle: Color = BorderSubtle,
    val textPrimary: Color = TextPrimary,
    val textSecondary: Color = TextSecondary,
    val accentPrimary: Color = AccentPrimary,
    val accentSuccess: Color = AccentSuccess,
    val accentError: Color = AccentError,
    val accentWarning: Color = AccentWarning,
    val accentInfo: Color = AccentInfo,
    val editorSurface: Color = EditorSurface,
    val editorGutter: Color = EditorGutter,
    val editorCurrentLine: Color = EditorCurrentLine,
    val editorBracketMatch: Color = EditorBracketMatch,
    val editorFindMatch: Color = EditorFindMatch,
    val syntaxKeyword: Color = SyntaxKeyword,
    val syntaxAnnotation: Color = SyntaxAnnotation,
    val syntaxType: Color = SyntaxType,
    val syntaxFunction: Color = SyntaxFunction,
    val syntaxString: Color = SyntaxString,
    val syntaxNumber: Color = SyntaxNumber,
    val syntaxComment: Color = SyntaxComment,
    val syntaxNodePath: Color = SyntaxNodePath,
    val syntaxSection: Color = SyntaxSection,
    val syntaxOperator: Color = SyntaxOperator,
    val syntaxDefault: Color = SyntaxDefault,
    val tintScript: Color = TintScript,
    val tintScene: Color = TintScene,
    val tintResource: Color = TintResource,
    val tintConfig: Color = TintConfig,
    val tintJson: Color = TintJson,
    val tintMedia: Color = TintMedia,
)

val LocalAppTokens = staticCompositionLocalOf { AppTokens() }

private val DarkColorScheme = darkColorScheme(
    primary = AccentPrimary,
    onPrimary = TextPrimary,
    primaryContainer = Color(0xFF4C1125),
    onPrimaryContainer = TextPrimary,
    secondary = AccentSuccess,
    onSecondary = BgBase,
    secondaryContainer = Color(0xFF123624),
    onSecondaryContainer = TextPrimary,
    tertiary = AccentInfo,
    onTertiary = BgBase,
    background = BgBase,
    onBackground = TextPrimary,
    surface = SurfaceElevated,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceSecondary,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = BgBase,
    surfaceContainerLow = EditorGutter,
    surfaceContainer = SurfaceElevated,
    surfaceContainerHigh = SurfaceSecondary,
    surfaceContainerHighest = Color(0xFF232D40),
    outline = BorderSubtle,
    outlineVariant = Color(0xFF1D2636),
    error = AccentError,
    onError = TextPrimary,
)

val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

object GDScriptPadTheme {
    val tokens: AppTokens
        @Composable get() = LocalAppTokens.current
}

@Composable
fun GDScriptPadTheme(
    content: @Composable () -> Unit,
) {
    val tokens = AppTokens()
    CompositionLocalProvider(LocalAppTokens provides tokens) {
        MaterialTheme(
            colorScheme = DarkColorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content,
        )
    }
}
