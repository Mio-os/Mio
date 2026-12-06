package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedBodyBlock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.model.ChatMessage

internal data class MessageReadRow(val index: Int) {
    fun key(messages: List<ChatMessage>): String = messages[index].id
}

internal data class ReadBlockKey(val message: String, val part: Int, val ordinal: Int)
internal data class ReadPart(val message: String, val part: Int)

internal val LocalReadPositions = staticCompositionLocalOf<BodyReadPositions?> { null }
internal val LocalReadOrdinal = compositionLocalOf<Int?> { null }
internal val LocalReadPart = compositionLocalOf<ReadPart?> { null }

internal class BodyReadPositions {
    private class PlacedBlock(var coordinates: LayoutCoordinates, var width: Int, var density: Density)

    var viewport: LayoutCoordinates? = null
    private val positions = mutableMapOf<ReadBlockKey, PlacedBlock>()
    private val expansions = mutableMapOf<ReadBlockKey, Boolean>()

    fun place(key: ReadBlockKey, coordinates: LayoutCoordinates, width: Int, density: Density) {
        val block = positions[key]
        if (block == null) {
            positions[key] = PlacedBlock(coordinates, width, density)
        } else {
            block.coordinates = coordinates
            block.width = width
            block.density = density
        }
    }

    fun remove(key: ReadBlockKey) {
        positions.remove(key)
        expansions.remove(key)
    }

    fun expanded(key: ReadBlockKey, value: Boolean) { expansions[key] = value }

    fun capture(messageId: String, viewportTop: Int): SavedBodyBlock? {
        val root = viewport?.takeIf { it.isAttached } ?: return null
        for ((key, block) in positions) {
            val coordinates = block.coordinates
            if (key.message != messageId || !coordinates.isAttached) continue
            val y = root.localPositionOf(coordinates, Offset.Zero).y
            val local = viewportTop - y
            if (local >= 0 && local < coordinates.size.height) {
                return SavedBodyBlock(
                    key.part, key.ordinal, local.toInt(), block.width, block.density.fontScale, block.density.density, expansions[key],
                )
            }
        }
        return null
    }
}

@Composable
internal fun Modifier.trackReadBlock(index: Int): Modifier {
    if (LocalBodyStreaming.current) return this
    val positions = LocalReadPositions.current ?: return this
    val part = LocalReadPart.current ?: return this
    val density = LocalDensity.current
    val width = LocalConfiguration.current.screenWidthDp
    val key = ReadBlockKey(part.message, part.part, index)
    DisposableEffect(positions, key) { onDispose { positions.remove(key) } }
    // onPlaced 仅在布局落位时登记活 LayoutCoordinates 引用，纯滚动平移不触发全局位置遍历；
    // 真实视口坐标在停稳/离场 capture() 时按需懒查。
    return onPlaced { positions.place(key, it, width, density) }
}

internal val LocalRestoredReadBlock = compositionLocalOf<SavedBodyBlock?> { null }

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
    val block = LocalRestoredReadBlock.current ?: return null
    return block.expanded.takeIf { part.part == block.part && ordinal == block.ordinal }
}
