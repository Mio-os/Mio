package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import kotlin.math.ceil

// 悬浮顶栏尺寸：按钮与底部 SegmentTabAction（Dimens.segmentTabActionSize = 44dp）严格同大，图标 20dp
private val TopBarControlSize = Dimens.segmentTabActionSize
private val TopBarBackIconSize = 20.dp
private val TopBarTopSpacing = 8.dp
private val TopBarBottomSpacing = 8.dp
private val TopBarCapsuleGap = Dimens.segmentTabActionGap
private val TopBarTitlePaddingH = Dimens.segmentTabTextPaddingH
private val TopBarActionsPaddingH = 4.dp
private val TopBarTitleShiftY = 8.dp
private val LargeTitleStartPadding = 20.dp
private val LargeTitleBottomPadding = 6.dp
private const val LargeTitleFadeRate = 1.4f
private const val TitlePillEnterStart = 0.35f

// 悬浮顶栏行总高（不含状态栏），供内容区首项顶部让位
internal val SettingsFloatingTopBarHeight = TopBarTopSpacing + TopBarControlSize + TopBarBottomSpacing

// 展开态大标题占位保底高，未滚动时填补顶部空旷感；实际高度按字体放缩自适应防 1.3x 裁切
internal val SettingsFloatingLargeTitleHeight = 44.dp

@Composable
internal fun settingsFloatingLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(SettingsFloatingLargeTitleHeight, textHeight + LargeTitleBottomPadding)
}

// 悬浮胶囊统一材质：接入全局三档材质——玻璃走液态玻璃，纯色/质感与底部 SegmentTabRow/SegmentTabAction 完全同源
@Composable
private fun Modifier.settingsFloatingCapsule(glassBackdrop: Backdrop?): Modifier {
    val surfaceEngine = LocalSurfaceEngine.current
    if (surfaceEngine.navUsesGlass) {
        return this.liquidGlassNavBar(backdrop = glassBackdrop)
    }
    val barStyle = surfaceEngine.surface(SurfaceSlot.BottomBar, null)
        .copy(elevation = Dimens.segmentTabElevation)
    return this.surface(barStyle, LocalMioStyleKit.current.tokens.shapes.pill)
}

// 设置页签页悬浮透明顶栏：无整条挡板底色；独立返回圆钮 + 常驻交替标题胶囊 + 自适应右侧操作胶囊。
// 滚动折叠进度仅经 lambda 透传至绘制期 graphicsLayer，避免滚动首帧触发整壳重组或中途冷挂载液态玻璃节点。
@Composable
internal fun SettingsFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    glassBackdrop: Backdrop?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = TopBarTopSpacing,
            ),
        horizontalArrangement = Arrangement.spacedBy(TopBarCapsuleGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsFloatingBackButton(onBack = onBack, glassBackdrop = glassBackdrop)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                SettingsFloatingTitleCapsule(
                    title = title,
                    collapseProgress = collapseProgress,
                    glassBackdrop = glassBackdrop,
                )
            }
        }
        SettingsFloatingActionsCapsule(
            glassBackdrop = glassBackdrop,
            topBarActions = topBarActions,
        )
    }
}

// 内容顶部大标题占位：静止时占位不空旷，随滚动仅在绘制期淡出，零组合期重算
@Composable
internal fun SettingsFloatingLargeTitle(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = settingsFloatingLargeTitleHeight(),
    startPadding: Dp = LargeTitleStartPadding,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = LargeTitleBottomPadding)
                .graphicsLayer {
                    alpha = (1f - collapseProgress() * LargeTitleFadeRate).coerceIn(0f, 1f)
                },
        )
    }
}

// 独立返回圆形按钮：与底部 SegmentTabAction 同宽同高（44dp），外层负责悬浮材质，内层裁剪圆形水波纹；
// 非栈顶（退出转场动画窗口）忽略点击，杜绝连点返回误弹出下层页面。
@Composable
private fun SettingsFloatingBackButton(
    onBack: () -> Unit,
    glassBackdrop: Backdrop?,
) {
    val isForeground = LocalNavForeground.current
    Box(
        modifier = Modifier
            .size(TopBarControlSize)
            .settingsFloatingCapsule(glassBackdrop),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(LocalMioStyleKit.current.tokens.shapes.pill)
                .clickable(role = Role.Button, onClick = { if (isForeground) onBack() }),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                contentDescription = stringResource(R.string.settings_back),
                modifier = Modifier.size(TopBarBackIconSize),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

// 独立交替标题胶囊：常驻上树预建图层，大标题滚走后仅在绘制期平滑浮现，杜绝首帧滚动中途挂载毛玻璃卡顿
@Composable
private fun SettingsFloatingTitleCapsule(
    title: String,
    collapseProgress: () -> Float,
    glassBackdrop: Backdrop?,
) {
    val shiftPx = with(LocalDensity.current) { TopBarTitleShiftY.toPx() }
    Box(
        modifier = Modifier
            .height(TopBarControlSize)
            .graphicsLayer {
                val pillAlpha = ((collapseProgress() - TitlePillEnterStart) / (1f - TitlePillEnterStart))
                    .coerceIn(0f, 1f)
                alpha = pillAlpha
                translationY = (1f - pillAlpha) * shiftPx
            }
            .settingsFloatingCapsule(glassBackdrop)
            .padding(horizontal = TopBarTitlePaddingH),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// 自适应右侧操作胶囊：关最小触达撑大，高度锁死 44dp（与 SegmentTabAction 同大）；空内容时不渲染底盘
@Composable
private fun SettingsFloatingActionsCapsule(
    glassBackdrop: Backdrop?,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    SubcomposeLayout { constraints ->
        val controlPx = TopBarControlSize.roundToPx()
        val padHPx = TopBarActionsPaddingH.roundToPx()
        val maxContentWidth = (constraints.maxWidth - padHPx * 2).coerceAtLeast(0)
        val loose = Constraints(
            minWidth = 0,
            maxWidth = maxContentWidth,
            minHeight = 0,
            maxHeight = controlPx,
        )
        val contentPlaceable = subcompose("actions") {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = topBarActions,
                )
            }
        }.firstOrNull()?.measure(loose)
        if (contentPlaceable == null || contentPlaceable.width == 0 || contentPlaceable.height == 0) {
            return@SubcomposeLayout layout(0, 0) {}
        }
        val capsuleH = controlPx
        val capsuleW = if (contentPlaceable.width <= capsuleH) {
            capsuleH.coerceAtMost(constraints.maxWidth)
        } else {
            (contentPlaceable.width + padHPx * 2).coerceAtMost(constraints.maxWidth)
        }
        val bgPlaceable = subcompose("bg") {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .settingsFloatingCapsule(glassBackdrop),
            )
        }.first().measure(Constraints.fixed(capsuleW, capsuleH))
        layout(capsuleW, capsuleH) {
            bgPlaceable.placeRelative(0, 0)
            contentPlaceable.placeRelative(
                x = (capsuleW - contentPlaceable.width) / 2,
                y = (capsuleH - contentPlaceable.height) / 2,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFloatingTopBarPreview() {
    MioTheme {
        SettingsFloatingTopBar(
            title = "工作环境",
            onBack = {},
            collapseProgress = { 1f },
            topBarActions = {},
            glassBackdrop = null,
        )
    }
}
