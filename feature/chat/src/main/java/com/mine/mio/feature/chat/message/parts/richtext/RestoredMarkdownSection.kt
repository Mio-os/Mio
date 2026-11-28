package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.BodyPageCharBudget
import com.mine.mio.core.contentui.render.BodyPageMaxBlocks
import com.mine.mio.core.contentui.render.MarkdownArtifact
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.ReadBodySlice
import dev.chrisbanes.haze.HazeState

internal val MarkdownBlockGap = 12.dp

@Composable
internal fun RestoredMarkdownSection(
    artifact: MarkdownArtifact,
    slice: ReadBodySlice,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    if (slice.range.isEmpty() || slice.range.first < 0) return
    val top = if (slice.range.first > 0 && slice.restore == null && !slice.beforeAnchor) MarkdownBlockGap else 0.dp
    val bottom = if (slice.beforeAnchor) MarkdownBlockGap else 0.dp
    Column(Modifier.padding(top = top, bottom = bottom), verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
        for (index in slice.range.first..slice.range.last.coerceAtMost(artifact.stableBlocks.lastIndex)) {
            val block = artifact.stableBlocks[index]
            key(block.stableKey) {
                ReadableMarkdownBlock(block, index, hazeState, htmlEnabled)
            }
        }
    }
}

internal fun bodyPageStart(prefix: IntArray, before: Int): Int {
    var start = before - 1
    while (start > 0 && before - start < BodyPageMaxBlocks &&
        prefix[before] - prefix[start - 1] <= BodyPageCharBudget
    ) start--
    return start.coerceAtLeast(0)
}
