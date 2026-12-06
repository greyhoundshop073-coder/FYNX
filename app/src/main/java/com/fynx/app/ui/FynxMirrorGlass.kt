package com.fynx.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

/** Shared Haze source for the current themed screen. */
internal val LocalFynxHazeState = compositionLocalOf<HazeState?> { null }

/** Adds source-backed backdrop blur; without a source it safely keeps the translucent fallback. */
@Composable
internal fun Modifier.fynxMirrorGlass(): Modifier {
    val state = LocalFynxHazeState.current ?: return this
    return this.hazeEffect(state = state)
}

/** Neutral mirror-glass panel for cards, sheets and grouped controls. */
@Composable
internal fun FynxMirrorGlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    content: @Composable () -> Unit
) {
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val rim = if (isLight) Color.White.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.34f)
    Surface(
        modifier = modifier.fynxMirrorGlass(),
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (isLight) 0.34f else 0.22f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, rim),
        tonalElevation = 0.dp,
        shadowElevation = 7.dp,
        content = content
    )
}
