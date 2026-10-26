package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

/**
 * 工具详情页（配置弹窗「工具」块**单击**进入；默认**本地工具**页签）：
 * 样式与「参数」页同一套——从主格栅左滑进来；页内底部挂**记忆页同款的悬浮药丸页签条**
 * （`SegmentTabRow`，2026-10-26 用户令），两个页签 = 本地工具 / MCP。
 *
 * ⚠ 内容本体由 **app 薄壳经 slot 注入**（`content`）：工具内容住 `feature:tools`，
 * 本件住 `feature:chat`，架构禁止 feature 互依赖 ⇒ 依赖方向由 app 层装配，不在本文件 import。
 * 页签状态留在本页（弹窗关闭即复位到「本地工具」，与详情页不是常驻态同口径）。
 */
@Composable
internal fun ToolsDetailPage(
    onBack: () -> Unit,
    /** 页签内容：0 = 本地工具，1 = MCP（由 app 层注入两个 Body）。 */
    content: @Composable (tab: Int) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(ToolsLocalTab) }
    val labels = listOf(
        stringResource(R.string.chat_config_tools_local),
        stringResource(R.string.chat_config_tools_mcp),
    )
    ConfigDetailPage(
        title = stringResource(R.string.chat_config_tools),
        onBack = onBack,
        bottomBar = {
            SegmentTabRow(
                tabs = labels,
                selected = tab,
                onSelect = { tab = it },
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            content(tab)
        }
    }
}

/** 页签序号：本地工具（默认页签）。 */
internal const val ToolsLocalTab = 0

/** 页签序号：MCP。 */
internal const val ToolsMcpTab = 1

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ToolsDetailPagePreview() {
    MineChatTheme {
        ToolsDetailPage(onBack = {}) { tab ->
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                val count = if (tab == ToolsLocalTab) 4 else 2
                repeat(count) { index ->
                    ConfigDetailSection(title = "分区 ${index + 1}") {
                        Text(
                            text = if (tab == ToolsLocalTab) "本地工具占位 $index" else "MCP 占位 $index",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}
