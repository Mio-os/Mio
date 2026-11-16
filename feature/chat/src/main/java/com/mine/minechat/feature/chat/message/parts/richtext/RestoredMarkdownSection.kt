package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.message.ReadBodySlice
import dev.chrisbanes.haze.HazeState

private val RestoredParagraphGap = 12.dp

@Composable
internal fun RestoredMarkdownSection(
    artifact: MarkdownArtifact,
    slice: ReadBodySlice,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    if (slice.range.isEmpty() || slice.range.first < 0) return
    val top = if (slice.range.first > slice.block.ordinal) RestoredParagraphGap else 0.dp
    val bottom = if (slice.range.last < slice.block.ordinal) RestoredParagraphGap else 0.dp
    Column(Modifier.padding(top = top, bottom = bottom), verticalArrangement = Arrangement.spacedBy(RestoredParagraphGap)) {
        for (index in slice.range.first..slice.range.last.coerceAtMost(artifact.blocks.lastIndex)) {
            ReadableMarkdownBlock(artifact, index, hazeState, htmlEnabled)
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
