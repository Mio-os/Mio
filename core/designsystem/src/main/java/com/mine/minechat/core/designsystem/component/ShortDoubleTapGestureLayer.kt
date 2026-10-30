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
 * 短双击（200ms）三击手势层：单击 / 双击 / 长按，**外加长按的抬手回调**。
 *
 * 通过覆盖 [LocalViewConfiguration] 的双击超时，[detectTapGestures] 的「单击延迟确认」窗口从系统默认
 * 300ms 缩到 200ms：
 * - 单击 = 抬起后 200ms 内无第二次按下；
 * - 双击 = 首次抬起后 200ms 内再次按下并抬起；
 * - 长按仍走系统默认 500ms。
 *
 * foundation 的 [detectTapGestures] 无法直接传双击窗口参数（其内部读取 AwaitPointerEventScope 的
 * viewConfiguration），故用 CompositionLocal 包裹 pointerInput 以注入 200ms 双击窗口。
 * 覆盖确实生效：LayoutNode 从 `LocalViewConfiguration.current` 取到本层注入的值
 * → `setViewConfiguration` → pointerInput 节点 `getViewConfiguration()` 读的就是它。
 *
 * ## [onLongPressEnd]：长按抬手（2026-10-30 新增，语音输入用）
 *
 * `detectTapGestures` 的 `onLongPress` **只在按满阈值那一刻回调一次**，之后它内部执行
 * `awaitAllPointersUp()` 并**不通知我们手指何时抬起**。而「长按录音」需要：
 * 按下满阈值 → 开始录；**手指抬起 → 停止录**。
 *
 * 故本层用**两个并行 pointerInput**：
 * - ① 既有 `detectTapGestures`（单击/双击/长按起点，行为逐字不变）；
 * - ② 一个**独立**的 `awaitPointerEventScope` 监听全局按下/抬起，只在「已进长按态」时
 *   把抬起转成 [onLongPressEnd]。
 *
 * ②只在 longPressArmed 为真时动作，故**不影响**单击/双击路径（它们走完就 end，armed 恒 false）。
 *
 * ⚠ **使用红线：只在真有双击动作的地方用**（当前唯一消费方 = 输入栏装饰胶囊：单击开附件 / 双击回主页）。
 * 只要 [onDoubleTap] 非空，foundation 就**不会**在抬手帧回调单击——必须等满一个双击窗口确认没有第二击
 * （`awaitSecondDown` = `withTimeoutOrNull(doubleTapTimeoutMillis)`），且本层是裸 `pointerInput`、
 * **不带 indication**（无涟漪、无按压态、无震动）⇒ 全部延迟原样暴露给用户。
 * 历史缺陷：`ModelCard` 曾把它套在只有单击动作的模型行卡上（`onDoubleTap = onClick`），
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
    /**
     * 长按后**抬手**回调；null = 不需要（既有调用方零改动）。
     *
     * 语义：只有走完 [onLongPress] 的那次按压，抬起时才回调它。
     * 若长按期间手指移出边界（系统判定为取消），本回调**也会调用**——
     * 对录音来说「松手/移出」都该停，不需要区分。
     */
    onLongPressEnd: (() -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val doubleTapTimeoutMillis: Long get() = DoubleTapTimeoutMillis
        }
    }
    // 是否已进入长按态（由 ① 置位、由 ② 在抬起时消费并复位）
    val armed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    CompositionLocalProvider(LocalViewConfiguration provides config) {
        Box(
            modifier = modifier
                .pointerInput(onTap, onDoubleTap, onLongPress) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { onDoubleTap() },
                        onLongPress = {
                            armed.set(true)
                            onLongPress()
                        },
                    )
                }
                // ② 抬起监听：只有 armed 时才动作，故不干扰单击/双击
                .then(
                    if (onLongPressEnd == null) {
                        Modifier
                    } else {
                        Modifier.pointerInput(onLongPressEnd) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (!armed.get()) continue
                                    // 所有指针都抬起 = 松手（含移出边界被系统 cancel 的情况）
                                    val anyPressed = event.changes.any { it.pressed }
                                    if (!anyPressed) {
                                        // 先复位再回调：回调里可能同步重入（如立刻开始下一轮录音）
                                        armed.set(false)
                                        onLongPressEnd()
                                    }
                                }
                            }
                        }
                    },
                ),
        ) {
            content()
        }
    }
}
