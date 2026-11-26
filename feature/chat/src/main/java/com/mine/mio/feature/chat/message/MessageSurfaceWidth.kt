package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainWidth
import com.mine.mio.feature.chat.message.presentation.ChatRow

internal val LocalTimelineSurfaceGeometry = compositionLocalOf<TimelineSurfaceGeometry?> { null }

// Measure each row once at its natural width, then use the shared message width.
// The actual child stays start-aligned inside the right-aligned user bubble.
// Recording expanded output widths here would make a removed longest row sticky.
@Composable
internal fun Modifier.messageSurfaceWidth(row: ChatRow): Modifier {
    val geometry = LocalTimelineSurfaceGeometry.current ?: return this
    val decoration = row.decoration
    val sharedWidth by remember(geometry, decoration.surfaceOwnerId, decoration.surfaceRole, decoration.continuousSegment) {
        derivedStateOf(structuralEqualityPolicy()) { geometry.widthFor(row) }
    }
    return layout { measurable, constraints ->
        val child = measurable.measure(constraints.copy(minWidth = 0))
        val width = constraints.constrainWidth(maxOf(child.width, sharedWidth))
        val actual = !isLookingAhead
        layout(width, child.height) {
            if (actual) geometry.recordNaturalWidth(row, child.width)
            child.placeRelative(0, 0)
        }
    }
}
