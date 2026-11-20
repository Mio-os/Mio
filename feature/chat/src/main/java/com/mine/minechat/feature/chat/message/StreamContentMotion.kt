package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.minechat.feature.chat.message.parts.LocalBodyStreaming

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

// Only animate appends within one foreground observation. Installing the size modifier
// starts from its first natural measurement, even if the replay was delivered late.
@Composable
internal fun Modifier.streamContentSize(text: String): Modifier {
    val streaming = LocalBodyStreaming.current
    val observation = remember { TextLayoutObservation() }
    if (!streaming && !observation.continuous) return this
    val foreground = LocalStreamForeground.current?.value
    // Home restores an authoritative first snapshot. Measure it at natural size with the
    // size modifier already installed, so the very next foreground append can interpolate.
    val returning = LocalHomeReturnPresentation.current
    val continuous = foreground != null && (observation.foreground === foreground &&
        (observation.continuous || streaming && text != observation.text) ||
        returning && streaming && observation.text == null)
    SideEffect {
        observation.foreground = foreground
        observation.text = text
        observation.continuous = continuous
    }
    if (!continuous) return this
    return if (returning) animateContentSize(tween(HomeAppendMillis, easing = LinearEasing)) else animateContentSize()
}

private const val HomeAppendMillis = 240

private class TextLayoutObservation {
    var foreground: Any? = null
    var text: String? = null
    var continuous = false
}
