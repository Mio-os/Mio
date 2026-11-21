package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration

private const val DoubleTapTimeoutMillis = 200L

// 单击要等双击窗口且本层无 indication，只给确实需要双击的控件使用。
@Composable
fun ShortDoubleTapGestureLayer(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPressEnd: (() -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val doubleTapTimeoutMillis: Long get() = DoubleTapTimeoutMillis
        }
    }
    // 输入栏重组时更新回调，保留正在进行的手势。
    val tap = rememberUpdatedState(onTap)
    val doubleTap = rememberUpdatedState(onDoubleTap)
    val longPress = rememberUpdatedState(onLongPress)
    val longPressEnd = rememberUpdatedState(onLongPressEnd)

    CompositionLocalProvider(LocalViewConfiguration provides config) {
        Box(
            modifier = modifier.pointerInput(Unit) {
                var holding = false
                detectTapGestures(
                    onTap = { tap.value() },
                    onDoubleTap = { doubleTap.value() },
                    onLongPress = {
                        holding = true
                        longPress.value()
                    },
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (holding) {
                                holding = false
                                longPressEnd.value?.invoke()
                            }
                        }
                    },
                )
            },
        ) {
            content()
        }
    }
}
