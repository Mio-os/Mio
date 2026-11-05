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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.ShortDoubleTapGestureLayer
import com.mine.minechat.core.designsystem.component.rememberVibrator
import com.mine.minechat.feature.chat.composer.ComposerPillWaveform.drawPillWaveform
import com.mine.minechat.feature.chat.voice.VoiceInputState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

// 胶囊震动的时长（毫秒；对齐设置页滑块 SwipeHapticMs）
internal const val pillHapticMs = 30L
// 录音波形色：与白线把手同族——纯白描边 + 低透明填充，在毛玻璃面上与把手一体
internal val pillWaveformColor = Color.White

// 装饰胶囊热区 + 面视觉：透明点击层（200ms 双击窗口）+ 白线把手/四色描边自绘，并向 app 壳上报缩放锚点。
// 长按 = 手势选择：独立 Popup 浮层（不裁剪、浮在消息列表上）里扇形蒙版 + 配置|语音|＋ 三圆扇形排布；
// 滑到语音区即录、滑离即停；配置区松手开配置；空区松手取消。
@Composable
internal fun ComposerDecorPill(
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    // 语音区进出：进 = 开始录音，离/在场松手 = 停录并识别
    onPillVoiceStart: () -> Unit,
    onPillVoiceEnd: () -> Unit,
    // 配置区松手：打开配置菜单（宿主在 ComposerBar，锚定本胶囊）
    onPillConfigClick: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    // 语音输入状态/响度（null = 只读页不启用语音；Recording 期胶囊画波形）。
    voiceState: StateFlow<VoiceInputState>?,
    pillAmplitude: StateFlow<Float>?,
    modifier: Modifier = Modifier,
) {
    val vibrate = rememberVibrator()
    val density = LocalDensity.current
    // 手势选择器状态：浮现 + 当前手指所在区 + 浮层是否挂载（只在长按期间挂——全屏窗会吃触摸，平时绝不能存在）
    var selectorShown by remember { mutableStateOf(false) }
    var overlayMounted by remember { mutableStateOf(false) }
    var hoveredZone by remember { mutableIntStateOf(-1) }
    // 胶囊在窗口中的矩形（全屏浮层的定位基准；手势命中判定同用这套几何）
    var pillRect by remember { mutableStateOf<Rect?>(null) }
    // 三区圆心（胶囊局部坐标，手势命中判定用）：±60° 扇弧等角分布
    val zoneCenters = remember(density) {
        val cx = with(density) { ComposerDimens.pillWidth.toPx() } / 2f
        val cy = with(density) { ComposerDimens.buttonSize.toPx() } / 2f
        selectorCenterOffsets(density).map { Offset(cx + it.x, cy + it.y) }
    }
    val zoneRadiusPx = with(density) { selectorZoneRadius.toPx() }
    // 全屏浮层偏移（相对胶囊左上角）：让浮层内容原点对齐窗口原点
    val overlayOffset = remember(pillRect) {
        val r = pillRect ?: return@remember IntOffset.Zero
        IntOffset(-r.left.roundToInt(), -r.top.roundToInt())
    }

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
        // 长按 = 手势选择器浮现（震动一拍代表「出来了」）；录音不再这里起手
        onLongPress = {
            vibrate(pillHapticMs)
            hoveredZone = -1
            overlayMounted = true
            selectorShown = true
        },
        onLongPressEnd = {
            val zone = hoveredZone
            selectorShown = false
            hoveredZone = -1
            when (zone) {
                ZoneVoice -> onPillVoiceEnd()
                ZoneConfig -> onPillConfigClick()
                else -> Unit
            }
        },
        onLongPressDrag = { pos ->
            val zone = zoneOf(pos, zoneCenters, zoneRadiusPx)
            if (zone != hoveredZone) {
                // 语音区进出沿：进 = 开录，离 = 停录识别（再进再录）
                if (hoveredZone == ZoneVoice && zone != ZoneVoice) onPillVoiceEnd()
                if (zone == ZoneVoice && hoveredZone != ZoneVoice) onPillVoiceStart()
                hoveredZone = zone
            }
        },
        modifier = modifier
            .size(width = ComposerDimens.pillWidth, height = ComposerDimens.buttonSize)
            // Container Transform：报整块矩形（bounds+圆角的 morph 起点），不再只报中心
            .onGloballyPositioned {
                val bounds = it.boundsInRoot()
                pillRect = bounds
                homeAnchor?.pillRect = bounds
            },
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
            ) {
                // 手势选择器浮层：仅长按期间挂载的全屏 Popup 窗（松手淡出后立即销毁——平时缺省不挂，绝不吞触摸）
                if (overlayMounted && pillRect != null) {
                    Popup(
                        alignment = Alignment.TopStart,
                        offset = overlayOffset,
                        properties = PopupProperties(focusable = false),
                    ) {
                        PillGestureSelector(
                            shown = selectorShown,
                            hoveredZone = hoveredZone,
                            pillRect = pillRect,
                            onHidden = { overlayMounted = false },
                        )
                    }
                }
            }
        },
    )
}
