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

// 列表壳：公式测量器 + 读位通道下发 + 触摸标志 + 反转 LazyColumn（index 0 = 视觉底原点）+ 右下角回底 FAB。
// contentPadding 物理上下语义不变：top = 视觉顶（滚动可穿入），bottom = 视觉底（输入栏上方留白）；
// 短内容贴视觉底（spacedBy 显式带 Bottom 对齐，与反转布局默认一致）。
@Composable
internal fun MessageListBody(
    listState: LazyListState,
    innerPadding: PaddingValues,
    listAnchor: ListAnchor,
    touchFlag: ListTouchFlag,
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
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxSize()
                    // 纯被动触摸标志：手指在屏时程序扫残差一律不发（Initial pass、零消费，不抢手势）
                    .trackListTouch(touchFlag)
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = Dimens.spacingL,
                    end = Dimens.spacingL,
                    top = Dimens.spacingL + contentTopInset,
                    bottom = Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM, Alignment.Bottom),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回原点（含内层预览恢复跟尾）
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
