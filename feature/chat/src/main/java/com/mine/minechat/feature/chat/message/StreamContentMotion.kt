package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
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

internal val LocalStreamForeground = compositionLocalOf<State<Any?>?> { null }

@Composable
internal fun rememberStreamForeground(): State<Any?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val foreground = remember(lifecycle) {
        mutableStateOf(if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) Any() else null)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> foreground.value = Any()
                Lifecycle.Event.ON_PAUSE -> foreground.value = null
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
    val continuous = foreground != null && observation.foreground === foreground &&
        (observation.continuous || streaming && text != observation.text)
    SideEffect {
        observation.foreground = foreground
        observation.text = text
        observation.continuous = continuous
    }
    return if (continuous) animateContentSize() else this
}

private class TextLayoutObservation {
    var foreground: Any? = null
    var text: String? = null
    var continuous = false
}
