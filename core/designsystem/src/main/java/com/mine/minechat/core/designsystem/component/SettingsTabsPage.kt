package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 页签式设置/编辑页统一骨架：折叠顶栏 + 固定页签行 + 页签内滚内容区。
 * 与 [SettingsPage]（整页单滚动）同族互补：需要「页签固定、各页签独立滚动」时用本骨架
 * （预设详情 / 预设条目编辑 / 世界书详情 / 世界书条目编辑 / 知识库详情五页共用，两次法则上提）。
 *
 * **键盘不变量（硬约束）**：骨架在 padding(innerPadding) 之后统一消费 IME inset
 * （imePadding）——键盘弹出时内容视口真实压缩，[CursorFollowTextField] 的外层
 * bringIntoView 顶起协议以此为物理前提。页面禁止自行处理键盘 inset、禁止绕开公共
 * 骨架手搭 Scaffold（历史缺陷：四页手搭骨架全部漏掉 imePadding，Scaffold 的
 * innerPadding 又不含 IME，键盘直接盖住多行输入框）。
 *
 * 页签行与「页签 → 内容」分发由调用方在 [content] 内给出（页签风格统一 [SegmentTabRow]
 * 胶囊——2026-09-17 拍板页签页唯一标准；PrimaryTabRow 仅底部弹层 Pager 场景（网络抓包详情），
 * 内容分支自持 weight(1f)+内滚）；[horizontalPadding] = true 时整列带页边距，
 * 内容页签自持 pageSideInset 时留 false、胶囊条经 modifier 自带水平页边距。
 * [snackbarHost] 零参 lambda 直传 Scaffold 同名槽（SettingsPage 2026-10-02 同款扩展）：
 * 需要提示条的页签页自持 [AppSnackbarState]、槽内写 `{ AppSnackbarHost(snackbarState) }`，
 * 不因此手搭 Scaffold。
 */
@Composable
fun SettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    horizontalPadding: Boolean = false,
    topBarActions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = topBarActions,
            )
        },
        snackbarHost = snackbarHost,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .then(
                    if (horizontalPadding) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
                ),
            content = content,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsTabsPagePreview() {
    MineChatTheme {
        SettingsTabsPage(
            title = "条目详情",
            onBack = {},
            horizontalPadding = true,
        ) {
            SegmentTabRow(
                tabs = listOf("基础", "激活", "其他"),
                selected = 0,
                onSelect = {},
                modifier = Modifier.padding(vertical = Dimens.spacingM),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = "名称", value = "示例条目", onValueChange = {})
                EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 6)
            }
        }
    }
}
