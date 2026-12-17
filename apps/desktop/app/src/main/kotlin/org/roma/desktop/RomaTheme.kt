// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import org.roma.desktop.generated.RomaColors
import org.roma.desktop.generated.RomaPalette

val LocalRoma = staticCompositionLocalOf { RomaPalette.light }

/** Same palette tokens as the phones and the Mac, following the system light or dark mode. */
@Composable
fun RomaTheme(content: @Composable () -> Unit) {
    val c: RomaColors = if (isSystemInDarkTheme()) RomaPalette.dark else RomaPalette.light
    val scheme = (if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, background = c.background, onBackground = c.text,
        surface = c.surface, onSurface = c.text, surfaceVariant = c.surfaceVariant, onSurfaceVariant = c.muted,
        outlineVariant = c.divider,
    )
    CompositionLocalProvider(LocalRoma provides c) { MaterialTheme(colorScheme = scheme, content = content) }
}
