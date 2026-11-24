package com.mine.mio.feature.chat.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties

/** Natural text bounds can precede the source container's final height. Keep both observations. */
internal data class HistorySourceFrame(
    val text: String,
    val naturalBottom: Float,
    val clippedBottom: Float,
    val geometry: List<Pair<Int, Float>>,
) {
    fun record(stage: String, markdown: Boolean, copies: Int, sourceLength: Int) =
        "HISTORY_SOURCE stage=$stage markdown=$markdown copies=$copies rendered=${text.length} " +
            "source=$sourceLength naturalBottom=$naturalBottom clippedBottom=$clippedBottom geometry=$geometry"
}

internal fun SemanticsNode.historySourceFrame(): HistorySourceFrame = HistorySourceFrame(
    text = config[SemanticsProperties.Text].joinToString("") { it.text },
    naturalBottom = positionInRoot.y + size.height,
    clippedBottom = boundsInRoot.bottom,
    geometry = generateSequence(layoutInfo.coordinates) { it.parentLayoutCoordinates }
        .map { it.size.height to it.localToRoot(Offset.Zero).y }.toList(),
)

/** Await delivery and settled layout, not an assumed number of animation frames. */
internal class HistorySourceReadiness(private val expected: String) {
    private var previous: HistorySourceFrame? = null
    private var stableFrames = 0

    fun accept(frame: HistorySourceFrame): Boolean {
        stableFrames = if (frame.text == expected && frame.geometry == previous?.geometry) stableFrames + 1 else 0
        previous = frame
        return stableFrames >= 3
    }
}
