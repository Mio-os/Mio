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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer

/**
 * 列表壳：公式测量器 + 读位通道 [LocalListAnchor] 下发 + LazyColumn + 右下角回底 FAB。
 *
 * ⚠ **顶部内衬的两种语义不可混用**：
 *  - [innerPadding] 的 top 走 `modifier.padding` ⇒ 压**容器**：视口从该高度之下才开始，内容
 *    **永远进不去**那块区域（普通顶栏要的就是这个：顶栏占位、消息不许穿）；
 *  - [contentTopInset] 走 `contentPadding.top` ⇒ 只定**首项起点**：内容可从该高度之下起步，
 *    但滚动时照常穿进那块区域（简洁悬浮顶栏要的就是这个：顶栏浮着、消息从它下面穿）。
 */
@Composable
internal fun MessageListBody(
    listState: LazyListState,
    innerPadding: PaddingValues,
    listAnchor: ListAnchor,
    fabVisible: Boolean,
    onJumpToBottom: () -> Unit,
    modifier: Modifier = Modifier,
    contentTopInset: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val latexMeasurer = rememberLatexInlineMeasurer()
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalLatexMeasurer provides latexMeasurer,
            LocalListAnchor provides listAnchor,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    top = Dimens.spacingL + contentTopInset,
                    bottom = Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回底（含内层预览恢复跟尾）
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
