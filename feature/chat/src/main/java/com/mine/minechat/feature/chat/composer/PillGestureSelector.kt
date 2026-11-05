package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R

// 手势选择器私有尺寸（集中声明）
internal val selectorIconSize = 52.dp
private val selectorIconInternal = 24.dp
// 扇形半径：三圆心到胶囊圆心的距离
internal val selectorArcRadius = 84.dp
// 扇形蒙版半径 = 弧半径 + 圆半径 + 包边
private val selectorSectorRadius = 120.dp
// 扇形张角：以正上方为轴左右各半（总 90°）
private const val SelectorSectorHalfAngle = 45f
// 命中判定半径（比图标半径略放，容手指粗细）
internal val selectorZoneRadius = 34.dp
// 浮层窗尺寸：宽 = 2×扇形半径，高 = 扇形半径 + 半胶囊（胶囊圆心落在窗底内收半胶囊处）
internal val selectorPopupWidth = selectorSectorRadius * 2
internal val selectorPopupHeight = selectorSectorRadius + ComposerDimens.buttonSize / 2

// 手势选择器三区：左 = 配置 / 中 = 语音 / 右 = 加号占位
internal const val ZoneConfig = 0
internal const val ZoneVoice = 1
internal const val ZonePlus = 2

// 手势选择器浮层体（宿主 = ComposerDecorPill 的 Popup）：扇形蒙版（窗底中点为轴、正上方 ±45°）
// + 配置|语音|＋ 三圆扇形排布；手指所在圆高亮。独立窗恒实体底（§3.11 不采毛玻璃）。
@Composable
internal fun PillGestureSelector(
    shown: Boolean,
    hoveredZone: Int,
) {
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.8f, animationSpec = tween(120)),
        exit = fadeOut(tween(100)),
    ) {
        val maskColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
        // 三圆圆心（浮层窗局部坐标，dp 转 Float）：窗底中点内收半胶囊 = 胶囊圆心
        val cx = (selectorPopupWidth / 2).value
        val cy = (selectorPopupHeight - ComposerDimens.buttonSize / 2).value
        val diag = selectorArcRadius.value * 0.7071f
        val arcR = selectorArcRadius.value
        val half = selectorIconSize.value / 2f
        Box(
            modifier = Modifier
                .size(width = selectorPopupWidth, height = selectorPopupHeight)
                .drawBehind { drawSectorMask(color = maskColor) },
        ) {
            listOf(
                Offset(cx - diag, cy - diag),
                Offset(cx, cy - arcR),
                Offset(cx + diag, cy - arcR),
            ).forEachIndexed { index, center ->
                SelectorIcon(
                    icon = selectorIconOf(index),
                    contentDescription = selectorDescOf(index),
                    hovered = hoveredZone == index,
                    modifier = Modifier.offset(x = (center.x - half).dp, y = (center.y - half).dp),
                )
            }
        }
    }
}

// 扇形蒙版：以浮层窗底中点（= 胶囊圆心）为轴、正上方 ±45° 的扇形（饼切），半径盖过三圆外沿。
private fun DrawScope.drawSectorMask(color: Color) {
    val cx = size.width / 2f
    val cy = size.height - with(this) { ComposerDimens.buttonSize.toPx() } / 2f
    val r = selectorSectorRadius.toPx()
    val rect = Rect(center = Offset(cx, cy), radius = r)
    val path = Path().apply {
        moveTo(cx, cy)
        // 画布角度：270° = 正上方；从 225° 扫到 315°
        arcTo(rect, startAngleDegrees = 270f - SelectorSectorHalfAngle, sweepAngleDegrees = SelectorSectorHalfAngle * 2f, forceMoveTo = false)
        close()
    }
    drawPath(path, color = color, style = Fill)
}

// 单个选择圆：高亮 = primaryContainer 底 + 主色图标；常态 = surfaceContainerHigh 底 + 次色图标。
@Composable
private fun SelectorIcon(
    icon: ImageVector,
    contentDescription: String,
    hovered: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = if (hovered) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.size(selectorIconSize),
    ) {
        Box(contentAlignment = Alignment.Center) {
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

// 命中判定：最近的区圆心距离 ≤ 半径即命中；都不在 = -1（手指留在胶囊上/空白处）。
internal fun zoneOf(pos: Offset, centers: List<Offset>, radius: Float): Int {
    centers.forEachIndexed { index, center ->
        val dx = pos.x - center.x
        val dy = pos.y - center.y
        if (dx * dx + dy * dy <= radius * radius) return index
    }
    return -1
}
