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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.mine.minechat.core.designsystem.theme.Dimens

/**
 * 设置页统一骨架：折叠顶栏 + 可滚动内容区。
 * 所有设置页（含子页）共用，避免每页重复 Scaffold + nestedScroll + verticalScroll 样板。
 * 由 app/feature/settings/component 上提而成，被 model / assistant / provider / settings 四个 feature 复用（两次法则）。
 *
 * 参数补充（2026-10-02 空态统一批）：
 * - [snackbarHost]：直传 Scaffold 同名槽（零参 lambda——页面自持 [AppSnackbarState]，
 *   槽内写 `{ AppSnackbarHost(snackbarState) }`）——此前缺槽逼出五处手搭 Scaffold；
 * - [contentScrollable]：内容区是否套 verticalScroll（默认 true）。列表页传 false 后内容 Column
 *   高度有界，子项可 `fillMaxSize()`（空态双轴居中）或自持 LazyColumn（禁再套外层滚动，同向嵌套必崩）；
 *   折叠联动不受影响——nestedScroll 连接留在骨架上，子级滚动的位移照样冒泡上来收顶栏。
 */
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    contentScrollable: Boolean = true,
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
        bottomBar = bottomBar ?: {},
        snackbarHost = snackbarHost,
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