package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.feature.chat.R
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// 手势选择器私有尺寸（集中声明）
internal val selectorIconSize = 52.dp
private val selectorIconInternal = 24.dp
// 扇弧半径：三圆心到胶囊圆心的距离（够大才看得出弧）
internal val selectorArcRadius = 120.dp
// 扇形张角：以正上方为轴、左右各 45°（相邻圆心两两相隔 45°，总张角 90°）
internal val selectorSpreadDeg = 45f
// 命中判定半径（比图标半径略放，容手指粗细）
internal val selectorZoneRadius = 40.dp
// 阴影高度（悬浮圆的浮起量）
private val selectorItemElevation = 10.dp
// 全页压暗浓度（长按上下文菜单口径：页面退后、选项前出）
private const val SelectorScrimAlpha = 0.34f
// 入场/退场时长
private const val SelectorOpenMillis = 200
private const val SelectorCloseMillis = 160
// 错峰：中（语音）先出，两侧后出（占进度的比例）
private const val SelectorSideDelayFraction = 0.3f

// 手势选择器三区：左 = 配置 / 中 = 语音 / 右 = 加号占位
internal const val ZoneConfig = 0
internal const val ZoneVoice = 1
internal const val ZonePlus = 2

// 手势选择器浮层状态（页内图层，宿主 = ChatScaffoldContent 根）：
// 胶囊矩形（root 坐标）+ 浮现 + 当前手指所在区。页内图层不是独立窗口 ⇒ 能盖住系统状态栏，也绝不吞触摸。
internal class PillGestureOverlayState {
    var pillRect by mutableStateOf<Rect?>(null)
    var shown by mutableStateOf(false)
    var hoveredZone by mutableIntStateOf(-1)
}

// 触发点（胶囊）读取它写状态；宿主层读取它渲染
internal val LocalPillGestureOverlay = compositionLocalOf<PillGestureOverlayState?> { null }

// 三区圆心相对胶囊圆心的偏移（px）：±45° 扇弧（左/右在斜上方 45°、中在正上方）
internal fun selectorCenterOffsets(density: androidx.compose.ui.unit.Density): List<Offset> {
    val r = with(density) { selectorArcRadius.toPx() }
    val rad = Math.toRadians(selectorSpreadDeg.toDouble())
    val s = sin(rad).toFloat()
    val c = cos(rad).toFloat()
    return listOf(
        Offset(-r * s, -r * c),
        Offset(0f, -r),
        Offset(r * s, -r * c),
    )
}

// 手势选择器浮层体（页内图层，宿主 = ChatScaffoldContent 根、Scaffold 之后）：
// 全页压暗（含系统状态栏区）+ 三枚悬浮圆按 ±45° 扇弧排布（中先出、两侧错峰）；
// 悬浮圆 = 输入框同款颗粒表面 + 发丝描边 + 投影；手指所在圆高亮。整层随进度渐显渐隐。
@Composable
internal fun PillGestureSelector(state: PillGestureOverlayState) {
    val pillRect = state.pillRect ?: return
    val density = LocalDensity.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(state.shown) {
        if (state.shown) {
            progress.animateTo(1f, tween(SelectorOpenMillis))
        } else {
            progress.animateTo(0f, tween(SelectorCloseMillis))
        }
    }
    // 浮层自身在 root 坐标里的原点（root 坐标系与胶囊 pillRect 同源，减掉它即为图层局部坐标）
    var origin by remember { mutableStateOf(Offset.Zero) }

    // 悬浮圆表面：颗粒贴纸 + 发丝描边（同输入框；不采毛玻璃——底下是全页压暗，模糊无收益）
    val itemStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
    val highlightColor = MaterialTheme.colorScheme.primary
    val iconPx = with(density) { selectorIconSize.toPx() }
    val centers = remember(pillRect, density) {
        selectorCenterOffsets(density).map { off ->
            Offset(pillRect.center.x + off.x, pillRect.center.y + off.y)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        // 全页压暗：页面退后，三选项前出（长按上下文菜单口径）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value }
                .background(Color.Black.copy(alpha = SelectorScrimAlpha)),
        )
        centers.forEachIndexed { index, center ->
            val appear = staggeredAppear(progress.value, index)
            val local = Offset(center.x - origin.x, center.y - origin.y)
            SelectorItem(
                icon = selectorIconOf(index),
                contentDescription = selectorDescOf(index),
                hovered = state.hoveredZone == index,
                appear = appear,
                style = itemStyle,
                highlightColor = highlightColor,
                modifier = Modifier.offset {
                    IntOffset(
                        (local.x - iconPx / 2f).roundToInt(),
                        (local.y - iconPx / 2f).roundToInt(),
                    )
                },
            )
        }
    }
}

// 错峰进度：中（语音）从 0 起，两侧延后 SelectorSideDelayFraction 的进度再补满
private fun staggeredAppear(p: Float, zone: Int): Float {
    val start = if (zone == ZoneVoice) 0f else SelectorSideDelayFraction
    return ((p - start) / (1f - start)).coerceIn(0f, 1f)
}

// 单枚悬浮圆：颗粒/发丝表面 + 投影 + 高亮态；入场按 appear 缩放淡入（0.72 → 1）。
@Composable
private fun SelectorItem(
    icon: ImageVector,
    contentDescription: String,
    hovered: Boolean,
    appear: Float,
    style: com.mine.minechat.core.designsystem.theme.style.SurfaceStyle,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(selectorIconSize)
            .graphicsLayer {
                alpha = appear
                val s = 0.72f + 0.28f * appear
                scaleX = s
                scaleY = s
            }
            .shadow(selectorItemElevation, CircleShape, clip = false)
            .surface(style, CircleShape)
            .then(
                if (hovered) {
                    Modifier.border(1.5.dp, highlightColor, CircleShape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (hovered) highlightColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(selectorIconInternal),
        )
    }
}

// 命中判定：最近的区圆心距离 ≤ 半径即命中；都不在 = -1（手指留在胶囊上/空白处）。
internal fun zoneOf(pos: Offset, centers: List<Offset>, radius: Float): Int {
    centers.forEachIndexed { index, center ->
        val dx = pos.x - center.x
        val dy = pos.y - center.y
        if (dx * dx + dy * dy <= radius * radius) return index
    }
    return -1
}

// 三区图标与描述（索引即 ZoneConfig/ZoneVoice/ZonePlus）。
private fun selectorIconOf(zone: Int): ImageVector = when (zone) {
    ZoneConfig -> AppIcons.Settings_Config
    ZoneVoice -> AppIcons.Settings_Voice
    else -> AppIcons.Add
}

@Composable
private fun selectorDescOf(zone: Int): String = when (zone) {
    ZoneConfig -> stringResource(R.string.chat_config_box_desc)
    ZoneVoice -> stringResource(R.string.chat_pill_voice_desc)
    else -> stringResource(R.string.chat_new_chat)
}
