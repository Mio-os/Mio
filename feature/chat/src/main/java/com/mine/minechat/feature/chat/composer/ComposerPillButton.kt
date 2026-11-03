package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.ShortDoubleTapGestureLayer
import com.mine.minechat.core.designsystem.component.rememberVibrator
import com.mine.minechat.feature.chat.composer.ComposerPillWaveform.drawPillWaveform
import com.mine.minechat.feature.chat.voice.VoiceInputState
import kotlinx.coroutines.flow.StateFlow

// 胶囊震动的时长（毫秒；对齐设置页滑块 SwipeHapticMs）
internal const val pillHapticMs = 30L
// 录音波形色：与白线把手同族——纯白描边 + 低透明填充，在毛玻璃面上与把手一体
internal val pillWaveformColor = Color.White

/**
 * 装饰胶囊热区 + 面视觉（2026-11-04 为守 300 硬门自 ComposerBottomRow 拆出独立件）：
 * 透明点击层（200ms 双击窗口）+ 面视觉自绘（白线把手/四色描边动画）；
 * 挖格线环仍在外层气泡 drawWithContent（见 [drawDecorPillHole]），此处不画背景。
 * 锚点报告挂在 size 之后：bounds = 整胶囊，中心即缩放焦点（缩放为 graphicsLayer 纯变换
 * 不触发重布局 → 锚点天然冻结在手势必现时刻，键盘收展等真实布局变化才重报）。
 *
 * 语音反馈（2026-11-04 用户令：长按录音要有可感知）：起手震动一拍 +
 * Recording 期胶囊内画绕中线对称的响度曲线（[ComposerPillWaveform]）。
 */
@Composable
internal fun ComposerDecorPill(
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    onPillLongClick: () -> Unit,
    onPillLongPressEnd: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    /** 语音输入状态/响度（null = 只读页不启用语音；Recording 期胶囊画波形）。 */
    voiceState: StateFlow<VoiceInputState>?,
    pillAmplitude: StateFlow<Float>?,
    modifier: Modifier = Modifier,
) {
    val vibrate = rememberVibrator()
    // 主页缩放锚点（designsystem 公共层桥上报 app 壳；@Preview 等未 provide 时 null → 壳侧回退默认锚点）
    val homeAnchor = LocalHomeZoomAnchor.current
    // 生成周期动态动画（自 ComposerBar 下移，随胶囊面走）：等待期呼吸闪烁（0.15↔1 · 2s 循环）、
    // 接收期旋转（2s/圈）。idle 不画，transition 空闲也转、开销可忽略
    val pillTransition = rememberInfiniteTransition(label = "pill-border")
    val pulseAlpha by pillTransition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pill-pulse",
    )
    val spinDeg by pillTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
        label = "pill-spin",
    )
    // 语音波形：amplitude 流只读 .value 不 collect，历史推进是唯一状态写点（20Hz 一次重组）
    val waveform = ComposerPillWaveform.rememberPillWaveform(voiceState, pillAmplitude)
    ShortDoubleTapGestureLayer(
        onTap = { vibrate(pillHapticMs); onAttachTap() },
        onDoubleTap = { vibrate(pillHapticMs); onPillDoubleClick() },
        // 长按 = 语音录音起：震动一拍代表「开始录了」（用户令——无反馈则用户无法感知）
        onLongPress = { vibrate(pillHapticMs); onPillLongClick() },
        onLongPressEnd = onPillLongPressEnd,
        modifier = modifier
            .size(width = ComposerDimens.pillWidth, height = ComposerDimens.buttonSize)
            // Container Transform：报整块矩形（bounds+圆角的 morph 起点），不再只报中心
            .onGloballyPositioned { homeAnchor?.pillRect = it.boundsInRoot() },
        content = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawDecorPillFace(
                            messageAnimation = messageAnimation,
                            generating = generating,
                            awaitingFirstToken = awaitingFirstToken,
                            pulseAlpha = pulseAlpha,
                            spinDeg = spinDeg,
                        )
                        // 录音期叠加波形曲线（覆盖在白线把手之上，松手即随状态隐藏）
                        waveform?.takeIf { it.visible }?.let { drawPillWaveform(it.samples, pillWaveformColor) }
                    },
            )
        },
    )
}
