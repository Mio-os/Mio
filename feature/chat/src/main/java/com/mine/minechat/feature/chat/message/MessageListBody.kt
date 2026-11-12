package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer

// 等待指示器浮层（2026-11-12 方案 B）：底边距视口底（= 输入栏上沿）的净空；
// 锚点 = 列表壳底、与 item 内容无关 ⇒ 不随气泡滚动、不被裁、间距恒等于设计值。
private val GeneratingIndicatorBottomInset = 20.dp
private const val GeneratingIndicatorEnterMillis = 220
private const val GeneratingIndicatorExitMillis = 300

// 列表壳：公式测量器 + 读位通道下发 + 触摸标志 + 正向 LazyColumn（新内容在底，锚定边 = 首可见项顶边）+ 右下角回底 FAB。
// contentPadding 物理上下语义：top = 视觉顶（滚动可穿入），bottom = 输入栏上方留白（底锚线，与 Effects 读数同源）；
// 短内容贴视觉顶（AI 助手式文档观感：新会话自顶向下写，非 IM 贴底）。
@Composable
internal fun MessageListBody(
    listState: LazyListState,
    innerPadding: PaddingValues,
    listAnchor: ListAnchor,
    touchFlag: ListTouchFlag,
    followState: FollowState,
    probeSlot: Int,
    onJumpToBottom: () -> Unit,
    // 等待指示器（首响 / 轮间 / 流程节点）：浮层绘制，不参与 item 布局
    awaiting: Boolean = false,
    awaitingNode: String? = null,
    awaitingRetry: String? = null,
    modifier: Modifier = Modifier,
    contentTopInset: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val latexMeasurer = rememberLatexInlineMeasurer()
    // 取证（随全局 ProbeGate）：jank 心跳 + Body 重组标记（判「content lambda 是否换新实例」）
    ChatScrollJankTickerHost(probeSlot)
    if (ProbeGate.ON) SideEffect { ChatScrollProbe.ev("Body重组", slot = probeSlot) }
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalLatexMeasurer provides latexMeasurer,
            LocalListAnchor provides listAnchor,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // 纯被动触摸标志：手指在屏时程序钉底一律不发（Initial pass、零消费，不抢手势）
                    .trackListTouch(touchFlag)
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    top = Dimens.spacingL + contentTopInset,
                    bottom = bottomAnchorPadding(innerPadding),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM, Alignment.Top),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }

        // 等待指示器浮层：贴视口底固定净空（净空 = 输入栏上沿往上 20dp），与气泡内容彻底解耦——
        // 贴底时气泡底边在锚线（48dp），指示器占 [底−48, 底−20]，正好落进空白带不压气泡；
        // 未贴底时指示器原地不动（不跟 item 滚、不被视口裁）。
        // ⚠ 必须叠加 innerPadding.bottom：本层 Box 的坐标系含输入栏区域（同 LazyColumn contentPadding
        // 与 FollowFab 两处先例），漏掉它 = 指示器被画到输入栏后面完全不可见（2026-11-12 实报）。
        AnimatedVisibility(
            visible = awaiting,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = innerPadding.calculateBottomPadding() + GeneratingIndicatorBottomInset),
            enter = fadeIn(tween(GeneratingIndicatorEnterMillis)),
            exit = fadeOut(tween(GeneratingIndicatorExitMillis)),
        ) {
            GeneratingIndicator(flowNode = awaitingNode, retryLabel = awaitingRetry)
        }

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回原点（含内层预览恢复跟尾）
        FollowFab(
            followState = followState,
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

// FAB 显隐跟随态读点收口：isFollowing 的组合读只住本壳——跟随翻转只重组 FAB 一角，
// MessageList/Body/LazyColumn/content 全不受牵连（可见项零重组合零重测量）。
// 注：2026-11-11 A/B 实证（压制 FAB 顿感仍在）FAB 浮现已排除出顿感成因，维持原显隐语义。
@Composable
private fun FollowFab(
    followState: FollowState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    JumpToBottomFab(visible = !followState.isFollowing, onClick = onClick, modifier = modifier)
}
