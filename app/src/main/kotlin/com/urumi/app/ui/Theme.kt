package com.urumi.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Name, color in light theme, color in dark theme. */
val ACCENTS = listOf(
    Triple("Mono", Color(0xFF111111), Color(0xFFF2F2F2)),
    Triple("Blue", Color(0xFF1D4ED8), Color(0xFF93B4FF)),
    Triple("Green", Color(0xFF15803D), Color(0xFF86D9A3)),
    Triple("Violet", Color(0xFF6D28D9), Color(0xFFC4A7FF)),
    Triple("Orange", Color(0xFFB45309), Color(0xFFFFC078)),
)

@Composable
fun UrumiTheme(theme: String, accent: Int, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val (_, light, night) = ACCENTS[accent.coerceIn(0, ACCENTS.lastIndex)]
    val scheme = if (dark) {
        darkColorScheme(
            primary = night, onPrimary = Color(0xFF111111),
            primaryContainer = Color(0xFF26262B), onPrimaryContainer = Color(0xFFF2F2F2),
            secondaryContainer = Color(0xFF2C2C33), onSecondaryContainer = Color(0xFFF2F2F2),
            background = Color(0xFF0E0E10), surface = Color(0xFF0E0E10),
        )
    } else {
        lightColorScheme(
            primary = light, onPrimary = Color.White,
            primaryContainer = Color(0xFFEDEDF0), onPrimaryContainer = Color(0xFF111111),
            secondaryContainer = Color(0xFFE4E4E9), onSecondaryContainer = Color(0xFF111111),
            background = Color(0xFFFAFAFA), surface = Color(0xFFFAFAFA),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
