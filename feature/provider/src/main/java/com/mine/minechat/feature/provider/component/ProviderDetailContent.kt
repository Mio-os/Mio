package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIcon
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

// 提供商详情页私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val ProviderTopBarBrandSize = 22.dp

/**
 * 详情页骨架：自持顶栏（品牌 logo + 名称 + 右上「保存」文字入口·仅配置页显示）+ 底部
 * NavigationBar 两页（配置/模型）+ HorizontalPager 横滑。**底部导航形态为用户拍板保留
 * （2026-09-17），勿改套 SettingsTabsPage/SegmentTabRow**；imePadding 只挂配置页
 * （[ProviderDetailPager] page 0 modifier，2026-10-07 下沉自 Pager 层）——键盘只压缩
 * 有输入框的表单页；模型页主界面零输入框、不吃键盘压缩（残留焦点重弹键盘时不再被
 * 顶起，换页清焦点在 Screen 层）。顶栏 logo/名称绑 savedName 已存快照——
 * 打字草稿不跟随、保存成功才更新；「保存」恒可点、失败靠字段标红拦截（2026-09-18 拍板，
 * 替代原配置页底部大按钮；删除入口留在列表页三点弹层）；
 * 自 ProviderDetailScreen 拆出守 200 行软上限（对齐 PresetDetailContent 先例）。
 *
 * 2026-09-26 ④ A批拆包：本函数只留 Scaffold 装配；顶栏拆出 [ProviderDetailTopBar]、
 * 横滑页体拆出 [ProviderDetailPager]。
 */
@Composable
internal fun ProviderDetailContent(
    uiState: ProviderDetailUiState,
    pagerState: PagerState,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onTypeChange: (ProviderType) -> Unit,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleEnabled: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onEditModel: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    onSave: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            ProviderDetailTopBar(
                savedName = uiState.savedName,
                showSaveAction = pagerState.currentPage == 0,
                onBack = onBack,
                onSave = onSave,
            )
        },
        bottomBar = { ProviderDetailTabBar(pagerState = pagerState, onTabSelect = onTabSelect) },
    ) { innerPadding ->
        ProviderDetailPager(
            uiState = uiState,
            pagerState = pagerState,
            innerPadding = innerPadding,
            onTypeChange = onTypeChange,
            onNameChange = onNameChange,
            onBaseUrlChange = onBaseUrlChange,
            onApiKeyChange = onApiKeyChange,
            onPathChange = onPathChange,
            onToggleEnabled = onToggleEnabled,
            onDeleteModel = onDeleteModel,
            onEditModel = onEditModel,
            onAddModel = onAddModel,
        )
    }
}

/** 详情页顶栏：返回 + 品牌 logo/已存名 + 右上「保存」文字入口（仅配置页显示，2026-09-18 拍板）。 */
@Composable
private fun ProviderDetailTopBar(
    savedName: String,
    showSaveAction: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(AppIcons.Back, contentDescription = stringResource(R.string.settings_back))
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                // 绑 savedName 已存快照（非 name 草稿）：打字顶栏不动，保存成功才跳变
                BrandIcon(
                    name = savedName,
                    modifier = Modifier.size(ProviderTopBarBrandSize),
                    type = BrandIconType.Provider,
                )
                Text(
                    text = savedName.ifBlank { stringResource(R.string.provider_title) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            // 右上「保存」文字入口（2026-09-18 拍板替代配置页底部大按钮）：
            // 仅配置页显示（模型页增删改即时落库、无保存语义）；恒可点、失败靠字段标红
            if (showSaveAction) {
                TextButton(onClick = onSave) {
                    Text(stringResource(R.string.provider_save))
                }
            }
        },
    )
}

/** 横滑页体：0=配置表单，1=模型网格；imePadding 只挂配置页——键盘仅压缩表单视口，
 * 模型页零输入框不吃键盘（否则换页焦点残留重弹键盘时，模型页悬浮工具栏会被顶起）。 */
@Composable
private fun ProviderDetailPager(
    uiState: ProviderDetailUiState,
    pagerState: PagerState,
    innerPadding: PaddingValues,
    onTypeChange: (ProviderType) -> Unit,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleEnabled: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onEditModel: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
    ) { page ->
        when (page) {
            0 -> ProviderConfigContent(
                uiState = uiState,
                onTypeChange = onTypeChange,
                onNameChange = onNameChange,
                onBaseUrlChange = onBaseUrlChange,
                onApiKeyChange = onApiKeyChange,
                onPathChange = onPathChange,
                onToggleEnabled = onToggleEnabled,
                // imePadding 挂表单页（2026-10-07 下沉自 Pager 层）：键盘只压缩有输入框的页
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
            )
            else -> ProviderModelsContent(
                models = uiState.models,
                availableModels = uiState.availableModels,
                availableModelsLoading = uiState.availableModelsLoading,
                onDeleteModel = onDeleteModel,
                onEditModel = onEditModel,
                onAddModel = onAddModel,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 底部导航两页：配置（齿轮）/ 模型（九宫格）。 */
@Composable
private fun ProviderDetailTabBar(
    pagerState: PagerState,
    onTabSelect: (Int) -> Unit,
) {
    NavigationBar {
        NavigationBarItem(
            selected = pagerState.currentPage == 0,
            onClick = { onTabSelect(0) },
            icon = { Icon(AppIcons.Settings_Preference, contentDescription = null) },
            label = { Text(stringResource(R.string.provider_tab_config)) },
        )
        NavigationBarItem(
            selected = pagerState.currentPage == 1,
            onClick = { onTabSelect(1) },
            icon = { Icon(AppIcons.Settings_Model, contentDescription = null) },
            label = { Text(stringResource(R.string.provider_tab_models)) },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailConfigPreview() {
    MineChatTheme {
        ProviderDetailContent(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                type = ProviderType.OpenAI,
                baseUrls = mapOf(ProviderType.OpenAI to "https://api.openai.com/v1"),
                paths = mapOf(ProviderType.OpenAI to "/chat/completions"),
            ),
            pagerState = rememberPagerState { 2 },
            onTabSelect = {},
            onBack = {},
            onTypeChange = {},
            onNameChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onPathChange = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onEditModel = {},
            onAddModel = {},
            onSave = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailModelsPreview() {
    MineChatTheme {
        ProviderDetailContent(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                type = ProviderType.OpenAI,
                models = listOf(
                    ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
                    ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI", abilities = setOf(ModelAbility.REASONING)),
                ),
            ),
            pagerState = rememberPagerState { 2 },
            onTabSelect = {},
            onBack = {},
            onTypeChange = {},
            onNameChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onPathChange = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onEditModel = {},
            onAddModel = {},
            onSave = {},
        )
    }
}
