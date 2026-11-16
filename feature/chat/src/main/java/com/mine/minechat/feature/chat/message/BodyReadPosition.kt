package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density

internal data class ReadBlockKey(val message: String, val part: Int, val ordinal: Int)
internal data class ReadPart(val message: String, val part: Int)

internal val LocalReadPositions = staticCompositionLocalOf<BodyReadPositions?> { null }
internal val LocalReadOrdinal = staticCompositionLocalOf<Int?> { null }
internal val LocalReadPart = staticCompositionLocalOf<ReadPart?> { null }

internal class BodyReadPositions {
    var viewport: LayoutCoordinates? = null
    private val positions = mutableMapOf<ReadBlockKey, LayoutCoordinates>()
    private val environments = mutableMapOf<ReadBlockKey, Pair<Int, Density>>()
    private val expansions = mutableMapOf<ReadBlockKey, Boolean>()
    var direction = 0
    var motion = 0L

    fun place(key: ReadBlockKey, coordinates: LayoutCoordinates, width: Int, density: Density) {
        positions[key] = coordinates
        environments[key] = width to density
    }

    fun remove(key: ReadBlockKey) {
        positions.remove(key)
        environments.remove(key)
        expansions.remove(key)
    }

    fun expanded(key: ReadBlockKey, value: Boolean) { expansions[key] = value }

    fun capture(messageId: String, viewportTop: Int): SavedBodyBlock? {
        val root = viewport?.takeIf { it.isAttached } ?: return null
        for ((key, coordinates) in positions) {
            if (key.message != messageId || !coordinates.isAttached) continue
            val y = root.localPositionOf(coordinates, Offset.Zero).y
            val local = viewportTop - y
            if (local >= 0 && local < coordinates.size.height) {
                val (width, density) = environments.getValue(key)
                return SavedBodyBlock(
                    key.part, key.ordinal, local.toInt(), width, density.fontScale, density.density, expansions[key],
                )
            }
        }
        return null
    }
}

@Composable
internal fun Modifier.trackReadBlock(index: Int): Modifier {
    val positions = LocalReadPositions.current ?: return this
    val part = LocalReadPart.current ?: return this
    val density = LocalDensity.current
    val width = LocalConfiguration.current.screenWidthDp
    val key = ReadBlockKey(part.message, part.part, index)
    DisposableEffect(positions, key) { onDispose { positions.remove(key) } }
    return onGloballyPositioned { positions.place(key, it, width, density) }
}

internal val LocalReadBodySlice = staticCompositionLocalOf<ReadBodySlice?> { null }

internal fun messageIdForReadKey(key: String): String = key.substringBefore("#read-")

@Composable
internal fun rememberReadExpansion(ordinal: Int, expanded: Boolean) {
    val positions = LocalReadPositions.current ?: return
    val part = LocalReadPart.current ?: return
    val key = ReadBlockKey(part.message, part.part, ordinal)
    SideEffect { positions.expanded(key, expanded) }
}

@Composable
internal fun restoredExpansion(ordinal: Int): Boolean? {
    val part = LocalReadPart.current ?: return null
    val slice = LocalReadBodySlice.current ?: return null
    if (slice.section != ReadSlice.Body || part.part != slice.block.part || slice.block.ordinal != ordinal) return null
    return slice.block.expanded
}
