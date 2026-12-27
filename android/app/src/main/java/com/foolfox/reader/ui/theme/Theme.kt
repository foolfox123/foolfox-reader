package com.foolfox.reader.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val PrimaryBlue = Color(0xFF1976D2)
private val PrimaryDark = Color(0xFF1565C0)

/** 书架状态栏色：与书架顶栏木色一致；阅读页按当前阅读主题覆盖，退出时恢复此色。 */
val ShelfStatusBarColor = Color(0xFF7D5532)

private val LightColors = lightColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBBDEFB),
    secondary = PrimaryDark,
    background = Color(0xFFFAFAFA),
    surface = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
)

@Composable
fun ReaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        // 仅设书架默认状态栏：阅读页由 ReaderScreen 按当前主题动态覆盖，
        // 用 DisposableEffect 而非 SideEffect，避免阅读页重组时把状态栏改回默认色。
        DisposableEffect(darkTheme) {
            val window = (view.context as Activity).window
            window.statusBarColor = ShelfStatusBarColor.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
            onDispose { }
        }
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
