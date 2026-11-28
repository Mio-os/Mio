package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.scrollableArea
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollByOffset
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

internal val LocalMessageScrollInput = staticCompositionLocalOf<MessageScrollInput?> { null }

/** The native scroll modifier keeps layout, range semantics and programmatic relocation.
 * Its input uses the same transaction protocol as the message list, including nested leftovers.
 */
@Composable
internal fun Modifier.messageVerticalScroll(
    state: ScrollState,
    input: MessageScrollInput? = LocalMessageScrollInput.current,
): Modifier {
    if (input == null) return verticalScroll(state)
    val observed = remember(input, state) { input.childState(state) }
    val scope = rememberCoroutineScope()
    return this
        .semantics {
            scrollBy { _, y -> scope.launch { input.scrollByUser(y, observed) }; true }
            scrollByOffset { offset -> Offset(0f, input.scrollByUser(offset.y, observed)) }
        }
        .scrollableArea(observed, Orientation.Vertical, overscrollEffect = null, bringIntoViewSpec = NativeListRelocation)
        .verticalScroll(state, enabled = false, overscrollEffect = null)
}
