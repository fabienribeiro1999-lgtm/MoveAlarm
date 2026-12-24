package com.movealarm.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Couleurs d'état : identiques en clair et en sombre, pour être reconnues d'un coup d'œil. */
object StateColors {
    val Walking = Color(0xFF14804A)
    val Stopped = Color(0xFFC8262C)
    val Idle = Color(0xFF55635C)
    val OnState = Color.White
}

private val Light = lightColorScheme(
    primary = Color(0xFF17201B),
    onPrimary = Color(0xFFF5F8F6),
    background = Color(0xFFF1F5F2),
    onBackground = Color(0xFF17201B),
    surface = Color(0xFFF1F5F2),
    onSurface = Color(0xFF17201B),
    surfaceVariant = Color(0xFFDFE7E2),
    onSurfaceVariant = Color(0xFF4A5850),
    outline = Color(0xFF7A8981),
    error = Color(0xFFB3181E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE9F0EC),
    onPrimary = Color(0xFF101613),
    background = Color(0xFF101613),
    onBackground = Color(0xFFE9F0EC),
    surface = Color(0xFF101613),
    onSurface = Color(0xFFE9F0EC),
    surfaceVariant = Color(0xFF232D28),
    onSurfaceVariant = Color(0xFFA9B8B0),
    outline = Color(0xFF75847C),
    error = Color(0xFFFF8A8A),
)

@Composable
fun MoveAlarmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
