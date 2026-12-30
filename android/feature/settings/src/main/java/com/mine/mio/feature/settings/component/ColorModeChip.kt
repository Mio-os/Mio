package com.mine.mio.feature.settings.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.rememberVibrator
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.feature.settings.R

// 滑动/分段三档从左到右：浅色 → 跟随系统 → 深色（系统居中，默认）
private val SlideOrder = listOf(ColorMode.Light, ColorMode.System, ColorMode.Dark)
private val chipWidth = 102.dp
private val chipHeight = 32.dp
private val chipPad = 3.dp
private val cellWidth = 32.dp
private val chipIconSize = 16.dp
private const val SwitchHapticMs = 25L

// 颜色模式三态紧凑图标分段胶囊（M3E 高阻尼弹簧滑块 + 点选/轻滑切换，克制不晃眼）
@Composable
internal fun ColorModeChip(
    current: ColorMode,
    onSelect: (ColorMode) -> Unit,
) {
    val vibrate = rememberVibrator()
    val currentIndex = SlideOrder.indexOf(current).coerceAtLeast(0)
    val indicatorOffset by animateDpAsState(
        targetValue = cellWidth * currentIndex,
        animationSpec = mioSpring(dampingRatio = 0.88f, stiffness = 520f),
        label = "color_mode_indicator",
    )

    val engine = LocalSurfaceEngine.current
    val pillShape = MaterialTheme.mioShapes.pill
    val iconPack = LocalMioIconPack.current
    Box(
        modifier = Modifier
            .width(chipWidth)
            .height(chipHeight)
            .surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape)
            .pointerInput(current) {
                var accumDx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { accumDx = 0f },
                ) { _, dragAmount ->
                    accumDx += dragAmount
                    val thresholdPx = cellWidth.toPx() * 0.55f
                    if (accumDx > thresholdPx && currentIndex < SlideOrder.lastIndex) {
                        accumDx = 0f
                        vibrate(SwitchHapticMs)
                        onSelect(SlideOrder[currentIndex + 1])
                    } else if (accumDx < -thresholdPx && currentIndex > 0) {
                        accumDx = 0f
                        vibrate(SwitchHapticMs)
                        onSelect(SlideOrder[currentIndex - 1])
                    }
                }
            }
            .padding(chipPad),
    ) {
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(cellWidth)
                .fillMaxHeight()
                .surface(engine.surface(SurfaceSlot.ControlRaised, null), pillShape),
        )
        Row(modifier = Modifier.matchParentSize()) {
            SlideOrder.forEach { mode ->
                val selected = mode == current
                val icon = iconPack.resolve(
                    when (mode) {
                        ColorMode.Light -> MioIconKey.Sun
                        ColorMode.System -> MioIconKey.Theme
                        ColorMode.Dark -> MioIconKey.Moon
                    },
                )
                val contentDesc = stringResource(
                    when (mode) {
                        ColorMode.Light -> R.string.settings_color_mode_light
                        ColorMode.System -> R.string.settings_color_mode_system
                        ColorMode.Dark -> R.string.settings_color_mode_dark
                    },
                )
                val tint by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.textColors.tertiary,
                    animationSpec = mioSpring(dampingRatio = 0.9f, stiffness = 520f),
                    label = "color_mode_tint",
                )
                Box(
                    modifier = Modifier
                        .width(cellWidth)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (!selected) {
                                    vibrate(SwitchHapticMs)
                                    onSelect(mode)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = contentDesc,
                        tint = tint,
                        modifier = Modifier.size(chipIconSize),
                    )
                }
            }
        }
    }
}
