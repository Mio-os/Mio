package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置页统一骨架：折叠顶栏 + 可滚动内容区，所有设置页共用。
// contentScrollable=false 时内容 Column 高度有界；提示条由 app 根层统一挂，页面只 show(...)
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    contentScrollable: Boolean = true,
    collapsible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    // collapsible=false = M3 pinned 语义：nestedScrollConnection 空转、顶部偏移恒 0，
    // 顶栏永远贴顶不参与滚动（编辑器这类「边滚边操作、按钮不能跑」的页面用）
    val scrollBehavior = if (collapsible) {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    } else {
        TopAppBarDefaults.pinnedScrollBehavior(topAppBarState)
    }

    Scaffold(
        containerColor = solidColor(SchemeColorSlot.SurfaceContainer),
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = topBarActions,
                collapsible = collapsible,
            )
        },
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .then(if (contentScrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(
                    start = Dimens.pageSideInset,
                    end = Dimens.pageSideInset,
                    bottom = Dimens.pageBottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            content = content,
        )
    }
}