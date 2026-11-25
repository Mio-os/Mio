package com.mine.mio.feature.chat.message

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// Actual consumed input inside a bounded child owns reading. Programmatic relocation
// keeps its Default priority and cannot detach the parent merely by changing geometry.
@Composable
internal fun rememberChildReadingScroll(state: ScrollableState): ScrollableState {
    val input = LocalMessageScrollInput.current
    val anchor = LocalListAnchor.current
    val observed = remember(input, state) { input?.childState(state) ?: state }
    return remember(observed, anchor) {
        object : ScrollableState by observed {
            override suspend fun scroll(scrollPriority: MutatePriority, block: suspend ScrollScope.() -> Unit) {
                observed.scroll(scrollPriority) {
                    val delegate = this
                    var reported = false
                    block(object : ScrollScope {
                        override fun scrollBy(pixels: Float): Float = delegate.scrollBy(pixels).also { consumed ->
                            if (!reported && scrollPriority == MutatePriority.UserInput && consumed != 0f) {
                                reported = true
                                anchor?.enterReading()
                            }
                        }
                    })
                }
            }
        }
    }
}
