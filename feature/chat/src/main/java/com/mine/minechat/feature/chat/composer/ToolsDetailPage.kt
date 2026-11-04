package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

/**
 * 工具详情页（配置弹窗「工具」块**单击**进入）：从主格栅左滑进来。
 * #67：**单页签**——只剩本地工具（勾选语义 = 常驻：勾 = 进上下文，不勾 = 沉池子靠 search_tools 揭示）；
 * 原「MCP」页签已退役（会话不再承载 MCP 配置，准入 = MCP 管理页 server 开关），
 * 底部药丸页签条随之拆除。
 *
 * ⚠ 内容本体由 **app 薄壳经 slot 注入**（`content`）：工具内容住 `feature:tools`，
 * 本件住 `feature:chat`，架构禁止 feature 互依赖 ⇒ 依赖方向由 app 层装配，不在本文件 import。
 */
@Composable
internal fun ToolsDetailPage(
    onBack: () -> Unit,
    /** 工具内容（由 app 层注入；入参 = 页签字号——单页签化后恒收 [ToolsLocalTab]，签名保留）。 */
    content: @Composable (tab: Int) -> Unit,
) {
    ConfigDetailPage(
        title = stringResource(R.string.chat_config_tools),
        onBack = onBack,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.fillMaxWidth(),
        ) {
            content(ToolsLocalTab)
        }
    }
}

/** 页签序号：本地工具（单页签化后仅存的一个）。 */
internal const val ToolsLocalTab = 0

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ToolsDetailPagePreview() {
    MineChatTheme {
        ToolsDetailPage(onBack = {}) { _ ->
            ConfigDetailSection(title = "本地工具") {
                Text(text = "本地工具占位", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
