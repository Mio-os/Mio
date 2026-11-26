package com.mine.mio.core.contentui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize

/** The payload revision that was actually placed, not the latest requested source revision. */
data class ContentPlacement(val request: ContentRequest, val size: IntSize)

@Composable
fun <T> rememberContentState(
    input: ContentInput,
    compiler: ContentCompiler<T>,
    ownerKey: Any = input.documentKey,
): ContentState<T> {
    val scope = rememberCoroutineScope()
    val latestCompiler by rememberUpdatedState(compiler)
    val session = remember(ownerKey) {
        ContentSession(scope, ContentCompiler { request -> latestCompiler.prepare(request) })
    }
    val state by session.state.collectAsState()
    LaunchedEffect(session, input) { session.update(input) }
    DisposableEffect(session) { onDispose { session.close() } }
    // Composition can observe the new identity before its update effect has run.
    return if (state.requested?.input?.documentKey == input.documentKey) state else ContentState()
}

/** Content is supplied by the host's renderer; this component never owns a bubble or scrolls a list. */
@Composable
fun <T> RichContent(
    state: ContentState<T>,
    modifier: Modifier = Modifier,
    onPlaced: ((ContentPlacement) -> Unit)? = null,
    unavailable: @Composable (ContentState<T>) -> Unit,
    content: @Composable (T) -> Unit,
) {
    val committed = state.committed
    val placement = if (committed != null && state.failure == null && onPlaced != null) {
        Modifier.onGloballyPositioned { onPlaced(ContentPlacement(committed.request, it.size)) }
    } else Modifier
    Box(modifier.then(placement)) {
        if (committed == null || state.failure != null) unavailable(state) else content(committed.value)
    }
}
