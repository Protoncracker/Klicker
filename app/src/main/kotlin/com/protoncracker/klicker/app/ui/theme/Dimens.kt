package com.protoncracker.klicker.app.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Canonical 4.dp-grid spacing, concentric radii, stroke, and touch-target tokens. */
public object Dimens {
    // Strict 4dp spacing grid
    public val SpaceXxs: Dp = 4.dp
    public val SpaceXs: Dp = 8.dp
    public val SpaceSm: Dp = 12.dp
    public val SpaceMd: Dp = 16.dp
    public val SpaceLg: Dp = 24.dp
    public val SpaceXl: Dp = 32.dp

    // Exactly 5 concentric radii
    public val RadiusXs: Dp = 4.dp
    public val RadiusSm: Dp = 8.dp
    public val RadiusMd: Dp = 16.dp
    public val RadiusLg: Dp = 24.dp

    public val ShapeXs: Shape = RoundedCornerShape(RadiusXs)
    public val ShapeSm: Shape = RoundedCornerShape(RadiusSm)
    public val ShapeMd: Shape = RoundedCornerShape(RadiusMd)
    public val ShapeLg: Shape = RoundedCornerShape(RadiusLg)
    public val RadiusFull: Shape = CircleShape

    // Hairline strokes, touch floors, and icon sizes
    public val StrokeThin: Dp = 1.dp
    public val StrokeMedium: Dp = 2.dp
    public val MinTouchTarget: Dp = 48.dp
    public val LargeTouchTarget: Dp = 56.dp
    public val TopBarMinHeight: Dp = 56.dp
    public val IconSm: Dp = 16.dp
    public val IconMd: Dp = 20.dp
    public val IconLg: Dp = 24.dp
}
