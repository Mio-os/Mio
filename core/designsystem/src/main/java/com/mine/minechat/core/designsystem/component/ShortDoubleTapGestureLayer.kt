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

// 双击判定窗口：200ms（区别于系统默认 300ms；输入区装饰胶囊专用，见类 KDoc 的使用红线）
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
 * 覆盖确实生效（2026-10-08 反编译核实）：LayoutNode 从 `LocalViewConfiguration.current` 取到本层注入的值
 * → `setViewConfiguration` → pointerInput 节点 `getViewConfiguration()` 读的就是它。
 *
 * ⚠ **使用红线：只在真有双击动作的地方用**（当前唯一消费方 = 输入栏装饰胶囊：单击开附件 / 双击回主页）。
 * 只要 [onDoubleTap] 非空，foundation 就**不会**在抬手帧回调单击——必须等满一个双击窗口确认没有第二击
 * （`awaitSecondDown` = `withTimeoutOrNull(doubleTapTimeoutMillis)`），且本层是裸 `pointerInput`、
 * **不带 indication**（无涟漪、无按压态、无震动）⇒ 全部延迟原样暴露给用户。
 * 历史缺陷（2026-10-08 拆除）：`ModelCard` 曾把它套在只有单击动作的模型行卡上（`onDoubleTap = onClick`），
 * 每次点击白等 200ms 且零反馈，用户体感「像有 0.5 秒延迟」；行卡自此改回 M3 标准点击。
 * 需要「快速连点只算一次动作」而**不能**延迟第一击时，正确手法 = 单击立即回调 + 消费方自设连点窗口
 * （先例：`ModelPickerSheet` 的行内连点保护）。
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