package com.mine.mio.core.contentui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize

/** The payload revision that was actually placed, not the latest requested source revision. */
data class ContentPlacement(val request: ContentRequest, val size: IntSize)

/** An observer receives the payload actually drawn, even while a newer source is pending. */
fun Modifier.contentPlacement(prepared: PreparedContent<*>?, onPlaced: (ContentPlacement) -> Unit): Modifier =
    if (prepared == null) this else onGloballyPositioned { onPlaced(ContentPlacement(prepared.request, it.size)) }

@Composable
fun <T> rememberContentState(
    input: ContentInput,
    compiler: ContentCompiler<T>,
    ownerKey: Any = input.documentKey,
): ContentState<T> {
    val scope = rememberCoroutineScope()
    val latestCompiler by rememberUpdatedState(compiler)
    val session = remember(ownerKey) {
        ContentSession(scope, object : ContentCompiler<T> {
            override suspend fun prepare(request: ContentRequest): T = latestCompiler.prepare(request)
            override fun cached(request: ContentRequest): T? = latestCompiler.cached(request)
        }).also { it.update(input) }
    }
    val state by session.state.collectAsState()
    LaunchedEffect(session, input) { session.update(input) }
    DisposableEffect(session) { onDispose { session.close() } }
    // 组合期纯只读查表：input 已变化但 LaunchedEffect 尚未执行时，先只读探测缓存直接当帧渲染，
    // 不写 ContentSession 状态、不启协程，彻底消除命中缓存仍晚一帧二次替换（A14）。
    if (state.requested?.input != input) {
        val previous = state.requested
        val probe = ContentRequest(
            input = input,
            epoch = (previous?.epoch ?: 0L) + if (previous == null || !continuesContentInput(previous.input, input)) 1L else 0L,
            revision = (previous?.revision ?: 0L) + 1L,
        )
        val cached = runCatching { latestCompiler.cached(probe) }.getOrNull()
        if (cached != null) {
            return ContentState(requested = probe, committed = PreparedContent(probe, cached))
        }
    }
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
    val geometry = rememberContentGeometry()
    val saved = geometry.value
    val input = state.requested?.input
    val reserve = if (committed == null && state.failure == null && input?.documentKey == saved.documentKey &&
        input.configurationKey == saved.configurationKey
    ) Modifier.heightIn(min = with(LocalDensity.current) { saved.height.toDp() }) else Modifier
    val measure = if (committed == null) Modifier else Modifier.onSizeChanged {
        val actual = committed.request.input
        geometry.value = ContentGeometry(actual.documentKey, actual.configurationKey, it.height)
    }
    val placement = if (onPlaced != null) {
        Modifier.contentPlacement(committed, onPlaced)
    } else Modifier
    Box(modifier.then(reserve).then(measure).then(placement)) {
        if (committed == null) unavailable(state) else content(committed.value)
    }
}
