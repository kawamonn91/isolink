package com.ttech.isolink.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** T-tech の共通の色（紙と墨の中間色＋朱） */
private val Shu = Color(0xFFC8402F)
private val Paper = Color(0xFFF6F3EC)
private val Ink = Color(0xFF26231F)

private val Light = lightColorScheme(
    primary = Shu,
    onPrimary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEAE5DA),
    onSurfaceVariant = Color(0xFF5A544B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE5705F),
    onPrimary = Color.Black,
    background = Color(0xFF1C1A17),
    onBackground = Color(0xFFEDE8DF),
    surface = Color(0xFF1C1A17),
    onSurface = Color(0xFFEDE8DF),
    surfaceVariant = Color(0xFF2E2A25),
    onSurfaceVariant = Color(0xFFC4BCB0),
)

@Composable
fun IsolinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
