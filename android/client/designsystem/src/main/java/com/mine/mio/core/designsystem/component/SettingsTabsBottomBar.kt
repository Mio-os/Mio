package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioTween

private const val TabsBottomBarTransitionMillis = 200

internal val LocalTabsGlassBackdrop = compositionLocalOf<Backdrop?> { null }

// SettingsTabsPage 的悬浮底部页签条：SegmentTabRow 药丸 wrap 居中 + 手势条避让 + 离底间距；
// 键盘弹出沉降隐藏、收起浮回；只做排布与透传，位置与拖动写入口由骨架给
@Composable
internal fun BoxScope.TabsBottomBar(
    tabs: List<String>,
    maxVisible: Int,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    // 唯一位置（翻页器宿主给；null = 药丸自己按 selectedTab 跟随）
    position: State<Float>? = null,
    // 气泡横拖：手指位移换算成「页」（拖滑块：向右 = 前进）；null = 不接手势
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    // 气泡松手：吸附目标页
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    glassBackdrop: Backdrop? = null,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val instant = LocalReducedMotion.current || LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            expandVertically(mioTween(TabsBottomBarTransitionMillis)) + fadeIn(mioTween(TabsBottomBarTransitionMillis))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(TabsBottomBarTransitionMillis)) + fadeOut(mioTween(TabsBottomBarTransitionMillis))
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                bottom = Dimens.segmentTabBottomMargin,
            )
        if (leading == null && trailing == null) {
            SegmentTabRow(
                tabs = tabs,
                maxVisible = maxVisible,
                selected = selectedTab,
                onSelect = onTabSelect,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = glassBackdrop,
                // 动态撑开：左右留 pageSideInset 屏幕边距，药丸撑满分段等分；浮于手势条上方
                modifier = barPadding,
            )
        } else {
            // 两侧动作圆：药丸收窄到中间 weight，圆与药丸同高、同底边距，共享液态玻璃 backdrop
            CompositionLocalProvider(LocalTabsGlassBackdrop provides glassBackdrop) {
                Row(
                    modifier = barPadding,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
                ) {
                    leading?.invoke()
                    SegmentTabRow(
                        tabs = tabs,
                        maxVisible = maxVisible,
                        selected = selectedTab,
                        onSelect = onTabSelect,
                        position = position,
                        onPositionDrag = onPositionDrag,
                        onPositionDragEnd = onPositionDragEnd,
                        glassBackdrop = glassBackdrop,
                        modifier = Modifier.weight(1f),
                    )
                    trailing?.invoke()
                }
            }
        }
    }
}
