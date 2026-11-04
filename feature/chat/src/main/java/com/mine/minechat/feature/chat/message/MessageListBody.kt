package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer

/**
 * 列表壳：CompositionLocal 下发（公式测量器 + 渲染提交脉冲 + 翻面落位原语 [ListAnchor]）+
 * LazyColumn（触摸标志/内边距/间距/可见顶边上报）+ 右下角回底 FAB。
 *
 * ④ B批拆包自 [MessageList]；因 MessageList.kt 撞 300 行硬限（台账 #31
 * 翻面落位需 +5 行 ⇒ 299/300 零余量），把壳体与 [rememberJumpFabVisible] 整体搬运至本文件
 * （**纯搬运、行为一字不改**），主件只留状态基建 + 副作用声明序。
 *
 * 公式测量器列表级创建一次、经适配层 LocalLatexMeasurer 下发（滚动卡顿治理第 2 层）：
 * 行内段落测量与块级公式冷绑定同步占位（LatexFormula 终尺寸占位）共享同一实例——
 * 列表 composition 不随 item 回收销毁，测量 LRU 跨回收存活，滚回全命中；无 provider 处各自建回退。
 *
 * ⚠ **顶部内衬的两种语义不可混用**：
 *  - [innerPadding] 的 top 走 `modifier.padding` ⇒ 压**容器**：视口从该高度之下才开始，内容
 *    **永远进不去**那块区域（普通顶栏要的就是这个：顶栏占位、消息不许穿）；
 *  - [contentTopInset] 走 `contentPadding.top` ⇒ 只定**首项起点**：内容可从该高度之下起步，
 *    但滚动时照常穿进那块区域（简洁悬浮顶栏要的就是这个：顶栏浮着、消息从它下面穿）。
 * 两者都写进 contentPadding 是错的（简洁形态就穿不过去了），都写进 modifier 也是错的
 * （会把悬浮顶栏当成占位顶栏）——此前把简洁内衬塞进 innerPadding 正是后者，真机表现为「挡住」。
 */
@Composable
internal fun MessageListBody(
    listState: LazyListState,
    touchFlag: ListTouchFlag,
    innerPadding: PaddingValues,
    renderTick: RenderCommitTick,
    listAnchor: ListAnchor,
    fabVisible: Boolean,
    onJumpToBottom: () -> Unit,
    modifier: Modifier = Modifier,
    /** 额外顶部内衬：只推后**首项起点**，不缩容器视口（悬浮顶栏穿越语义，见上方 KDoc）。 */
    contentTopInset: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val latexMeasurer = rememberLatexInlineMeasurer()
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalLatexMeasurer provides latexMeasurer,
            LocalRenderCommitTick provides renderTick,
            LocalListAnchor provides listAnchor,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .trackListTouch(touchFlag)
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    // 首项起点 = 常规留白 + 悬浮顶栏内衬（后者只影响起点，不影响滚动穿越）
                    top = Dimens.spacingL + contentTopInset,
                    bottom = Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回底指令
        JumpToBottomFab(
            visible = fabVisible,
            onClick = onJumpToBottom,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.spacingL,
                    bottom = innerPadding.calculateBottomPadding() + Dimens.spacingL,
                ),
        )
    }
}

/**
 * 「回到底部」FAB 显隐：离底（overhang > 跟随带宽 [followBand]）且未处于跟随。
 * 生成中 + 跟随时 overhang 会被 chunk 增长周期性顶高（下一帧钉底又拉回），用 !following 屏蔽闪烁；
 * 已脱离 / 非生成期无钉底，overhang 即真实离底距离。**读位电平也放行**（二十一拍）：用户展开在读、
 * 内容继续长高时，必须有一条真实存在的回底路径；只读判定，不碰滚动条。
 */
@Composable
internal fun rememberJumpFabVisible(
    listState: LazyListState,
    bottomPaddingPx: Float,
    generating: Boolean,
    followState: FollowState,
): Boolean {
    val density = LocalDensity.current
    val bandPx = with(density) { followBand.toPx() }
    val visible by remember(listState, bottomPaddingPx, generating, density) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            val overhang = (last.offset + last.size) - (info.viewportEndOffset - bottomPaddingPx)
            overhang > bandPx && (!generating || !followState.following || followState.isReading)
        }
    }
    return visible
}