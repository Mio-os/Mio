package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.ShortDoubleTapGestureLayer
import com.mine.minechat.core.designsystem.component.rememberVibrator
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.composer.ComposerPillWaveform.drawPillWaveform
import com.mine.minechat.feature.chat.voice.VoiceInputState
import kotlinx.coroutines.flow.StateFlow

// 胶囊震动的时长（毫秒；对齐设置页滑块 SwipeHapticMs）
internal const val pillHapticMs = 30L
// 录音波形色：与白线把手同族——纯白描边 + 低透明填充，在毛玻璃面上与把手一体
internal val pillWaveformColor = Color.White

// 长按手势选择器私有尺寸（集中声明）
private val selectorIconSize = 44.dp
private val selectorIconInternal = 20.dp
private val selectorSpacing = 56.dp
private val selectorRowGap = 12.dp
// 图标圆心距胶囊顶边的高度（局部坐标 y = -lift）
private val selectorLift = 40.dp
// 命中判定半径（比图标半径略放，容手指粗细）
private val selectorZoneRadius = 28.dp

// 手势选择器三区：左 = 配置 / 中 = 语音 / 右 = 加号占位
private const val ZoneConfig = 0
private const val ZoneVoice = 1
private const val ZonePlus = 2

// 装饰胶囊热区 + 面视觉：透明点击层（200ms 双击窗口）+ 白线把手/四色描边自绘，并向 app 壳上报缩放锚点。
// 长按 = 手势选择：上方浮现 配置|语音|＋ 三图标；滑到语音区即录、滑离即停；配置区松手开配置；空区松手取消。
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
    // 手势选择器状态：浮现 + 当前手指所在区
    var selectorShown by remember { mutableStateOf(false) }
    var hoveredZone by remember { mutableIntStateOf(-1) }
    // 三区圆心（局部坐标）：横排等距、纵排统一抬升
    val zoneCenters = remember(density) {
        val spacing = with(density) { selectorSpacing.toPx() }
        val lift = with(density) { selectorLift.toPx() }
        val cx = with(density) { ComposerDimens.pillWidth.toPx() } / 2f
        listOf(Offset(cx - spacing, -lift), Offset(cx, -lift), Offset(cx + spacing, -lift))
    }
    val zoneRadiusPx = with(density) { selectorZoneRadius.toPx() }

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
        onLongPress = { vibrate(pillHapticMs); hoveredZone = -1; selectorShown = true },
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
            ) {
                PillGestureSelector(
                    shown = selectorShown,
                    hoveredZone = hoveredZone,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = -(selectorLift + selectorIconSize / 2)),
                )
            }
        },
    )
}

// 手势选择器浮层：配置 | 语音 | ＋ 三圆横排，浮在胶囊上方；手指所在圆高亮。
@Composable
private fun PillGestureSelector(
    shown: Boolean,
    hoveredZone: Int,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.8f, animationSpec = tween(120)),
        exit = fadeOut(tween(100)),
        modifier = modifier,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(selectorRowGap)) {
            SelectorIcon(
                icon = AppIcons.Settings_Config,
                contentDescription = stringResource(R.string.chat_config_box_desc),
                hovered = hoveredZone == ZoneConfig,
            )
            SelectorIcon(
                icon = AppIcons.Settings_Voice,
                contentDescription = stringResource(R.string.chat_pill_voice_desc),
                hovered = hoveredZone == ZoneVoice,
            )
            SelectorIcon(
                icon = AppIcons.Add,
                contentDescription = stringResource(R.string.chat_new_chat),
                hovered = hoveredZone == ZonePlus,
            )
        }
    }
}

// 单个选择圆：高亮 = primaryContainer 底 + 主色图标；常态 = surfaceContainerHigh 底 + 次色图标。
@Composable
private fun SelectorIcon(icon: ImageVector, contentDescription: String, hovered: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (hovered) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.size(selectorIconSize),
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize(),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (hovered) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(selectorIconInternal),
            )
        }
    }
}

// 命中判定：最近的区圆心距离 ≤ 半径即命中；都不在 = -1（手指留在胶囊上/空白处）。
private fun zoneOf(pos: Offset, centers: List<Offset>, radius: Float): Int {
    centers.forEachIndexed { index, center ->
        val dx = pos.x - center.x
        val dy = pos.y - center.y
        if (dx * dx + dy * dy <= radius * radius) return index
    }
    return -1
}
