package com.mine.minechat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.preset.PresetViewModel
import com.mine.minechat.feature.preset.component.PresetListHost
import com.mine.minechat.feature.regex.RegexGroupViewModel
import com.mine.minechat.feature.regex.component.RegexGroupListHost
import com.mine.minechat.feature.worldbook.WorldBookViewModel
import com.mine.minechat.feature.worldbook.component.WorldBookListHost
import org.koin.androidx.compose.koinViewModel

// 「提示注入」页：合并预设/世界书/正则三入口为三页签；三个 feature 互不依赖，聚合页住 app 壳，
// 每段复用各自模块的 XxxListHost，仅 onBack=null + embedded=true
@Composable
fun PromptInjectionScreen(
    onBack: () -> Unit = {},
    onPresetClick: (TavernPreset) -> Unit = {},
    onBookClick: (WorldBook) -> Unit = {},
    onGroupClick: (String) -> Unit = {},
    presetViewModel: PresetViewModel = koinViewModel(),
    worldBookViewModel: WorldBookViewModel = koinViewModel(),
    regexGroupViewModel: RegexGroupViewModel = koinViewModel(),
) {
    // 默认页签 = 预设
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // 顶栏「+」= 当前页签的新建；按页签分令牌（只有被点段 +1），不会串开别页的新建弹窗
    var presetToken by rememberSaveable { mutableIntStateOf(0) }
    var bookToken by rememberSaveable { mutableIntStateOf(0) }
    var regexToken by rememberSaveable { mutableIntStateOf(0) }

    SettingsTabsPage(
        title = stringResource(com.mine.minechat.R.string.settings_prompt_injection),
        onBack = onBack,
        topBarActions = {
            androidx.compose.material3.IconButton(
                onClick = {
                    when (tab) {
                        0 -> presetToken++
                        1 -> bookToken++
                        else -> regexToken++
                    }
                },
            ) {
                androidx.compose.material3.Icon(
                    imageVector = com.mine.minechat.core.designsystem.icon.AppIcons.Add,
                    contentDescription = stringResource(com.mine.minechat.R.string.prompt_add),
                )
            }
        },
        tabs = listOf(
            stringResource(com.mine.minechat.R.string.prompt_tab_preset),
            stringResource(com.mine.minechat.R.string.prompt_tab_worldbook),
            stringResource(com.mine.minechat.R.string.prompt_tab_regex),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
    ) { animatedTab ->
        // 骨架无框：三个列表体与各自独立页共用（独立页由 SettingsPage 给框），页签形态由本页统一收口水平边距；
        // 工作区容器同款逻辑：weight 钉有界高度 + 顶距，页签体内自建滚动（SettingsTabsPage 骨架不代管滚动）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset)
                .padding(top = Dimens.spacingM),
        ) {
            when (animatedTab) {
                0 -> PresetListHost(
                    viewModel = presetViewModel,
                    onPresetClick = onPresetClick,
                    onBack = null,
                    embedded = true,
                    createToken = presetToken,
                )
                1 -> WorldBookListHost(
                    viewModel = worldBookViewModel,
                    onBookClick = onBookClick,
                    onBack = null,
                    embedded = true,
                    createToken = bookToken,
                )
                else -> RegexGroupListHost(
                    viewModel = regexGroupViewModel,
                    onGroupClick = onGroupClick,
                    onBack = null,
                    embedded = true,
                    createToken = regexToken,
                )
            }
        }
    }
}
