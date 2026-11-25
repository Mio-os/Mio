package com.mine.mio.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.HomeProcessMotion
import com.mine.mio.feature.chat.message.parts.LocalHomeProcessRecovery

internal val LocalHomeReturnPresentation = compositionLocalOf { false }
internal val LocalStreamForeground = compositionLocalOf<State<Any?>?> { null }

@Composable
internal fun rememberStreamForeground(): State<Any?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val returning = LocalHomeReturnPresentation.current
    val foreground = remember(lifecycle, returning) {
        val minimum = if (returning) Lifecycle.State.STARTED else Lifecycle.State.RESUMED
        mutableStateOf(if (lifecycle.currentState.isAtLeast(minimum)) Any() else null)
    }
    DisposableEffect(lifecycle, foreground) {
        var entering = returning && !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (entering && foreground.value == null) foreground.value = Any()
                Lifecycle.Event.ON_RESUME -> {
                    entering = false
                    if (foreground.value == null) foreground.value = Any()
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    entering = false
                    foreground.value = null
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return foreground
}

// Install the normal size owner with its first natural snapshot. The next foreground
// update animates from that measured baseline; Home has no persistent animation variant.
@Composable
internal fun Modifier.streamContentSize(text: String, sourceReady: Boolean = true): Modifier {
    val streaming = LocalBodyStreaming.current
    val observation = remember { TextLayoutObservation() }
    val foreground = LocalStreamForeground.current?.value
    val continuous = foreground != null && (streaming ||
        observation.foreground === foreground && observation.continuous)
    SideEffect {
        observation.foreground = foreground
        observation.continuous = continuous
    }
    val owner = LocalHomeProcessRecovery.current
    val receipt = remember(owner) { owner?.takeIf { it.pending }?.let(::HomeProcessMotion) }
    receipt?.sourceReady = sourceReady
    DisposableEffect(receipt) { onDispose { receipt?.dispose() } }
    val outer = if (receipt == null) this else onGloballyPositioned { receipt.placed(it.size.height) }
    val motion = if (continuous) outer.animateContentSize() else outer
    return if (receipt == null) motion else motion.onSizeChanged { receipt.natural(it.height) }
}

private class TextLayoutObservation {
    var foreground: Any? = null
    var continuous = false
}
