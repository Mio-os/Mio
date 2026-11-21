package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.theme.Dimens

// 工具页内容体（配置盒「工具」整页路由的正文）：单页只剩本地工具（勾 = 进上下文，不勾 = 靠 search_tools 揭示）。
// 内容本体由 app 薄壳经 slot 注入（工具内容住 feature:tools，本件不得 import）。
@Composable
internal fun ToolsDetailBody(
    // 工具内容（由 app 层注入；入参 = 页签字号，单页签化后恒收 ToolsLocalTab）。
    content: @Composable (tab: Int) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        modifier = Modifier.fillMaxWidth(),
    ) {
        content(ToolsLocalTab)
    }
}

// 页签序号：本地工具（单页签化后仅存的一个）。
internal const val ToolsLocalTab = 0
