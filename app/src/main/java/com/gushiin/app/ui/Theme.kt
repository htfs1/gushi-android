package com.gushiin.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF1D9BF0)
val Up = Color(0xFFE5484D)     // A 股习惯：红涨
val Down = Color(0xFF16A34A)   // 绿跌

private val Light = lightColorScheme(
    primary = Brand, onPrimary = Color.White,
    primaryContainer = Color(0xFFD7ECFD), onPrimaryContainer = Color(0xFF00344F),
    secondary = Color(0xFF52606D), secondaryContainer = Color(0xFFE6EBF0),
    background = Color(0xFFF4F5F7), surface = Color.White, onSurface = Color(0xFF14171A),
    surfaceVariant = Color(0xFFEFF2F5), onSurfaceVariant = Color(0xFF5B6670),
    outlineVariant = Color(0xFFE3E7EB),
    surfaceContainer = Color(0xFFF7F8FA), surfaceContainerHigh = Color(0xFFF0F2F5),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4DB3F5), onPrimary = Color(0xFF00213A),
    primaryContainer = Color(0xFF0D3A5C), onPrimaryContainer = Color(0xFFD7ECFD),
    secondary = Color(0xFFAAB8C2), secondaryContainer = Color(0xFF2A333C),
    background = Color(0xFF0F1419), surface = Color(0xFF161C22), onSurface = Color(0xFFE7E9EA),
    surfaceVariant = Color(0xFF222A31), onSurfaceVariant = Color(0xFF9AA6B0),
    outlineVariant = Color(0xFF2C353D),
    surfaceContainer = Color(0xFF1A2128), surfaceContainerHigh = Color(0xFF212931),
)

/** 0 跟随系统，1 浅色，2 深色 */
val themeMode = mutableIntStateOf(0)

@Composable
fun GushiTheme(content: @Composable () -> Unit) {
    val dark = when (themeMode.intValue) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

@Composable
fun isDark(): Boolean = when (themeMode.intValue) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
