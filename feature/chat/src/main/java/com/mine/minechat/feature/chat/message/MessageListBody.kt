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
import androidx.compose.ui.platform.LocalView
import com.mine.minechat.feature.chat.message.parts.StreamProbeHost
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer

/**
 * 列表壳：CompositionLocal 下发（公式测量器 + 渲染提交脉冲 + 翻面落位原语 [ListAnchor]）+
 * LazyColumn（触摸标志/内边距/间距/可见顶边上报）+ 右下角回底 FAB。
 *
 * 2026-09-26 ④ B批拆包自 [MessageList]；2026-10-09 因 MessageList.kt 撞 300 行硬限（台账 #31
 * 翻面落位需 +5 行 ⇒ 299/300 零余量），把壳体与 [rememberJumpFabVisible] 整体搬运至本文件
 * （**纯搬运、行为一字不改**），主件只留状态基建 + 副作用声明序。
 *
 * 公式测量器列表级创建一次、经适配层 LocalLatexMeasurer 下发（滚动卡顿治理第 2 层）：
 * 行内段落测量与块级公式冷绑定同步占位（LatexFormula 终尺寸占位）共享同一实例——
 * 列表 composition 不随 item 回收销毁，测量 LRU 跨回收存活，滚回全命中；无 provider 处各自建回退。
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
    content: LazyListScope.() -> Unit,
) {
    val latexMeasurer = rememberLatexInlineMeasurer()
    // TODO(debug) 滚动卡顿取证（结案后删）：帧间隔采样（App 侧节奏）+ 滚动停止时汇总落盘。
    // ⚠ 其「帧间隔异常」**不是** jank 判据（120Hz 下系统性高估，见 RichPerfProbe 类注释）。
    RichPerfScrollProbe(listState)
    // TODO(debug) 滚动卡顿取证（结案后删）：**平台口径掉帧**（FrameMetrics/DEADLINE）——回答
    // 「用户有没有掉帧」的权威源；与上面的 App 内部观测**分工不混用**，见 FrameJankProbe。
    FrameMetricsProbe(listState)
    // TODO(debug) 流式展开取证 v2（结案后删）：列表级常驻帧时间轴（被动不产帧、未武装零记录；
    // 十六拍——武装 = 任一思考卡点开，静息 1.5s/死线 10s 落盘；G 路 = 逐帧滚动指纹〔顶部展开抖 vs
    // 中间展开顺的补偿环验证，用户观察 2026-10-18〕）→ StreamProbe
    StreamProbeHost(view = LocalView.current, listState = listState)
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
                    .padding(top = innerPadding.calculateTopPadding())
                    // 可见顶边上报必须排在 padding 之后（拿到的是内容区顶边，而非外壳顶边）
                    .trackListTop(listAnchor),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    top = Dimens.spacingL,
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
 * 已脱离 / 非生成期无钉底，overhang 即真实离底距离。只读判定，不碰滚动条。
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
            overhang > bandPx && (!generating || !followState.following)
        }
    }
    return visible
}