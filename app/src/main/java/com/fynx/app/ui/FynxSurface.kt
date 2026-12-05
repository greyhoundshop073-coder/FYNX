package com.fynx.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Semantic surface treatments shared by FYNX screens.
 *
 * This is intentionally a visual-only primitive: callers own their content and behaviour.
 * Glass uses a translucent Material surface and a restrained rim; it does not apply runtime
 * blur, so it remains performant and visually predictable on every supported Android version.
 */
enum class FynxSurfaceStyle {
    STANDARD,
    RAISED,
    GLASS,
    FLOATING,
    SELECTED,
    SUBTLE
}

/**
 * A reusable FYNX surface for cards, grouped panels and floating content.
 *
 * Existing screens can migrate one surface at a time without changing their state, callbacks,
 * navigation, data loading or business logic.
 */
@Composable
fun FynxSurface(
    modifier: Modifier = Modifier,
    style: FynxSurfaceStyle = FynxSurfaceStyle.STANDARD,
    shape: Shape = MaterialTheme.shapes.medium,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit
) {
    val treatment = fynxSurfaceTreatment(style)

    Surface(
        modifier = modifier,
        shape = shape,
        color = treatment.color,
        contentColor = contentColor,
        tonalElevation = treatment.tonalElevation,
        shadowElevation = treatment.shadowElevation,
        border = treatment.border,
        content = content
    )
}

@Composable
private fun fynxSurfaceTreatment(style: FynxSurfaceStyle): SurfaceTreatment {
    val colors = MaterialTheme.colorScheme
    return when (style) {
        FynxSurfaceStyle.STANDARD -> SurfaceTreatment(
            color = colors.surface,
            border = BorderStroke(0.dp, Color.Transparent),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        )
        FynxSurfaceStyle.RAISED -> SurfaceTreatment(
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.42f)),
            tonalElevation = 1.dp,
            shadowElevation = 1.dp
        )
        FynxSurfaceStyle.GLASS -> SurfaceTreatment(
            color = colors.surface.copy(alpha = if (colors.background.luminance() > 0.5f) 0.88f else 0.78f),
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.28f)),
            tonalElevation = 1.dp,
            shadowElevation = 1.dp
        )
        FynxSurfaceStyle.FLOATING -> SurfaceTreatment(
            color = colors.surfaceContainerHigh.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.34f)),
            tonalElevation = 3.dp,
            shadowElevation = 6.dp
        )
        FynxSurfaceStyle.SELECTED -> SurfaceTreatment(
            color = colors.primaryContainer,
            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.32f)),
            tonalElevation = 1.dp,
            shadowElevation = 0.dp
        )
        FynxSurfaceStyle.SUBTLE -> SurfaceTreatment(
            color = colors.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.24f)),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        )
    }
}

private data class SurfaceTreatment(
    val color: Color,
    val border: BorderStroke,
    val tonalElevation: Dp,
    val shadowElevation: Dp
)

/**
 * Clickable counterpart for cards and grouped rows. Keeps click semantics on the actual surface
 * while sharing the same theme-aware treatment as non-interactive panels.
 */
@Composable
fun FynxClickableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FynxSurfaceStyle = FynxSurfaceStyle.RAISED,
    shape: Shape = MaterialTheme.shapes.medium,
    enabled: Boolean = true,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color? = null,
    border: BorderStroke? = null,
    content: @Composable () -> Unit
) {
    val treatment = fynxSurfaceTreatment(style)
    Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        color = containerColor ?: treatment.color,
        contentColor = contentColor,
        tonalElevation = treatment.tonalElevation,
        shadowElevation = treatment.shadowElevation,
        border = border ?: treatment.border,
        content = content
    )
}

