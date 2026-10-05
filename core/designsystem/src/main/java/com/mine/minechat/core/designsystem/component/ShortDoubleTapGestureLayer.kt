package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration

// 双击判定窗口：200ms（区别于系统默认 300ms），对齐输入区胶囊与提供商卡片
private const val DoubleTapTimeoutMillis = 200L

/**
 * 短双击（200ms）三击手势层：单击 / 双击 / 长按。
 *
 * 通过覆盖 [LocalViewConfiguration] 的双击超时，[detectTapGestures] 的「单击延迟确认」窗口从系统默认
 * 300ms 缩到 200ms：
 * - 单击 = 抬起后 200ms 内无第二次按下；
 * - 双击 = 首次抬起后 200ms 内再次按下并抬起；
 * - 长按仍走系统默认 500ms。
 *
 * foundation 的 [detectTapGestures] 无法直接传双击窗口参数（其内部读取 AwaitPointerEventScope 的
 * viewConfiguration），故用 CompositionLocal 包裹 pointerInput 以注入 200ms 双击窗口。
 */
@Composable
fun ShortDoubleTapGestureLayer(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {},
) {
    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val doubleTapTimeoutMillis: Long get() = DoubleTapTimeoutMillis
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides config) {
        Box(
            modifier = modifier.pointerInput(onTap, onDoubleTap, onLongPress) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { onLongPress() },
                )
            },
        ) {
            content()
        }
    }
}