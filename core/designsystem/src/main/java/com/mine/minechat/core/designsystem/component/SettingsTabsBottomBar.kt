package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.mine.minechat.core.designsystem.theme.Dimens

/**
 * [SettingsTabsPage] 的悬浮底部页签条：[SegmentTabRow] 药丸 wrap 居中（BottomCenter
 * overlay）+ 手势条避让 + 离底间距。**键盘沉降**：组合期读 IME inset（快照态，弹/收触发
 * 重组——ComposerBar 同款口径），键盘弹出即沉降隐藏（编辑时键盘独占底部），收起浮回。
 * 内容避让不在此层——宿主滚动容器自持 `Dimens.segmentTabClearance` 底距（见骨架 KDoc 规约）。
 *
 * 只做排布与透传：**位置**（[position]）与**位置的第二写入口**（[onPositionDrag] / [onPositionDragEnd]）都由骨架给，
 * 本件不产生任何状态。
 */
@Composable
internal fun BoxScope.TabsBottomBar(
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    /** 唯一位置（翻页器宿主给；null = 药丸自己按 [selectedTab] 跟随）。 */
    position: State<Float>? = null,
    /** 气泡横拖：手指位移换算成「页」（拖滑块：向右 = 前进）；null = 不接手势。 */
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    /** 气泡松手：吸附目标页。 */
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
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
                selected = selectedTab,
                onSelect = onTabSelect,
                position = position,
                onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                // 动态撑开（用户令「别写死」）：左右各留 pageSideInset 屏幕边距（与页面内容对齐），
                // 药丸在该范围内撑满、分段等分；底边距 segmentTabBottomMargin（人因学：12dp 贴底
                // 被用户判「太低」，28dp 脱离拇指遮挡区、悬浮感成立）；浮于手势条上方
                modifier = barPadding,
            )
        } else {
            // 两侧动作圆：药丸收窄到中间 weight，圆与药丸同高、同底边距
            Row(
                modifier = barPadding,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
            ) {
                leading?.invoke()
                SegmentTabRow(
                    tabs = tabs,
                    selected = selectedTab,
                    onSelect = onTabSelect,
                    position = position,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
            }
        }
    }
}
