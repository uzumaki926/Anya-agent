package com.anyaagent.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Aurora shape scale — calm rounded rectangles rather than pills everywhere.
 * Small radii belong to chips and badges, medium to inputs, large to cards.
 */
val GlassShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

/** Pill shape for chips and small action capsules. */
val AnyaPill = RoundedCornerShape(50)
