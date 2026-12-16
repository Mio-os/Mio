package com.mine.mio.feature.home.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.component.liquidGlassInteractiveLens
import com.mine.mio.core.designsystem.component.liquidGlassNavBar
import com.mine.mio.core.designsystem.component.liquidGlassTouchGlow
import com.mine.mio.core.designsystem.component.rememberGlassLensLift
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.feature.home.HomeTab
import com.mine.mio.feature.home.R
import com.mine.mio.feature.home.homeBottomBarHeight
import kotlin.math.abs
import kotlin.math.roundToInt

private const val glassLensPressedScale = 1.30f
private const val glassIconPressedScale = 1.22f
private const val glassDragStretchLimit = 0.14f

// 三层真液态玻璃底栏（与公共 SegmentTabRow 玻璃态共用 rememberGlassLensLift + homeBarSlotGesture）：
// 按下原地鼓起绝不瞬移 → 点击时随页面连续滑向目标槽位 → 抵达后柔和落平；过 touchSlop 才进弹簧拖动。
@Composable
internal fun GlassHomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onPlusClick: () -> Unit,
    onCreationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    glassBackdrop: Backdrop,
    pagerPosition: (() -> Float)? = null,
) {
    val tabsBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(glassBackdrop, tabsBackdrop)
    val (motion, lensSlot) = rememberHomeBarSlotMotion(selectedTab, pagerPosition)
    val lensLift = rememberGlassLensLift(
        currentPos = { lensSlot },
        settledTarget = selectedTab.slotIndex().toFloat(),
    )
    val pressProgress = lensLift.pressProgress
    val selectSlot: (Int) -> Unit = { idx ->
        when {
            idx <= 0 -> onHomeClick()
            idx == 1 -> onPetsClick()
            idx == 3 -> onCreationClick()
            idx >= 4 -> onSettingsClick()
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(homeBottomBarHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        val innerWidth = maxWidth - homeBarInnerPadding * 2
        val slotWidth = innerWidth / homeTotalSlots
        val lensWidth = (slotWidth - homeIndicatorHorizontalInset * 2).coerceAtLeast(homeIndicatorHeight)
        val lensInset = (slotWidth - lensWidth) / 2f

        // Layer 1：可见液态玻璃底座 + 落点光晕 + 常规图标
        Row(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassNavBar(backdrop = glassBackdrop, pressProgress = { pressProgress.value })
                .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { motion.touchPosition })
                .padding(horizontal = homeBarInnerPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconsStrip(tint = MaterialTheme.colorScheme.onSurfaceVariant, iconScale = { 1f })
        }

        // Layer 2：隐藏的高亮门板采样层（先画模糊玻璃门板 + 光晕，再画主色放大图标，防透镜戳穿底图）
        Row(
            modifier = Modifier
                .clearAndSetSemantics {}
                .fillMaxSize()
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .liquidGlassNavBar(backdrop = glassBackdrop, pressProgress = { pressProgress.value }, samplingLayer = true)
                .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { motion.touchPosition })
                .padding(horizontal = homeBarInnerPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconsStrip(
                tint = MaterialTheme.colorScheme.primary,
                iconScale = { lerp(1f, glassIconPressedScale, pressProgress.value) },
            )
        }

        // Layer 3：浮在图标之上的水滴放大镜透镜（绝不瞬移，与页面或弹簧跟手连续滑动）
        Box(
            modifier = Modifier
                .padding(horizontal = homeBarInnerPadding)
                .offset { IntOffset((slotWidth.toPx() * lensSlot + lensInset.toPx()).roundToInt(), 0) }
                .width(lensWidth)
                .height(homeIndicatorHeight)
                .liquidGlassInteractiveLens(
                    backdrop = combinedBackdrop,
                    pressProgress = { pressProgress.value },
                    scaleXProvider = {
                        val base = lerp(1f, glassLensPressedScale, pressProgress.value)
                        val stretch = (motion.dragVelocity * 0.015f).coerceIn(-glassDragStretchLimit, glassDragStretchLimit)
                        base * (1f + abs(stretch))
                    },
                    scaleYProvider = {
                        val base = lerp(1f, glassLensPressedScale, pressProgress.value)
                        val stretch = (motion.dragVelocity * 0.008f).coerceIn(-glassDragStretchLimit / 2f, glassDragStretchLimit / 2f)
                        base * (1f - abs(stretch))
                    },
                ),
        )

        // Layer 4：统一手势触控层（点击平滑滑向目标、过 touchSlop 才进拖动）+ 中央独立聊天球
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = homeBarInnerPadding)
                .homeBarSlotGesture(
                    motion = motion,
                    displaySlot = lensSlot,
                    selectedTab = selectedTab,
                    onSelectSlot = selectSlot,
                    handleTap = true,
                    lensLift = lensLift,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(2f))
            ChatOrb(onClick = onPlusClick, contentDescription = stringResource(R.string.home_chat_label))
            Spacer(Modifier.weight(2f))
        }
    }
}

@Composable
private fun RowScope.GlassIconsStrip(tint: Color, iconScale: () -> Float) {
    GlassIconCell(AppIcons.Home_Tab, stringResource(R.string.home_tab_home), "mio_home_tab_home", tint, iconScale)
    GlassIconCell(AppIcons.Home_Pets, stringResource(R.string.home_tab_pets), "mio_home_tab_pets", tint, iconScale)
    Spacer(Modifier.weight(1f))
    GlassIconCell(AppIcons.Home_Generation, stringResource(R.string.home_tab_creation), "mio_home_tab_creation", tint, iconScale)
    GlassIconCell(AppIcons.Settings_Preference, stringResource(R.string.home_tab_settings), "mio_home_tab_settings", tint, iconScale)
}

@Composable
private fun RowScope.GlassIconCell(icon: ImageVector, desc: String, tag: String, tint: Color, iconScale: () -> Float) {
    Box(
        modifier = Modifier
            .weight(1f)
            .height(homeChatOrbSize)
            .testTag(tag)
            .graphicsLayer {
                val s = iconScale()
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = desc, tint = tint, modifier = Modifier.size(homeSlotIconSize))
    }
}
