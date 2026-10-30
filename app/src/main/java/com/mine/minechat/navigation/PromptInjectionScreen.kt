package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.feature.preset.PresetViewModel
import com.mine.minechat.feature.preset.component.PresetListHost
import com.mine.minechat.feature.regex.RegexGroupViewModel
import com.mine.minechat.feature.regex.component.RegexGroupListHost
import com.mine.minechat.feature.worldbook.WorldBookViewModel
import com.mine.minechat.feature.worldbook.component.WorldBookListHost
import org.koin.androidx.compose.koinViewModel

/**
 * 「提示注入」页（2026-10-29 用户裁定：把设置「服务配置」里的预设 / 世界书 / 正则表达式
 * 三入口合并成一页）：底部药丸三段 = **预设（默认第一位）/ 世界书 / 正则表达式**。
 *
 * **为什么住 app 壳**：三个页面分属 `feature:preset` / `feature:worldbook` / `feature:regex`
 * 三个模块，任何单一 feature 都不能反向依赖别的 feature（架构铁律），只有 `app` 能聚合。
 *
 * **交互完整**（用户令「接入，只是接口变了」）：每段直接复用各自模块的 `XxxListHost`——
 * 新增 / 三点菜单（复制·重命名·导出·删除）/ SAF 导入导出**全部与独立页同一份逻辑**，
 * 唯一差别是 `onBack = null` + `embedded = true`（不渲染各自的顶栏返回头）。
 */
@Composable
fun PromptInjectionScreen(
    onBack: () -> Unit = {},
    onPresetClick: (String) -> Unit = {},
    onBookClick: (String) -> Unit = {},
    onGroupClick: (String) -> Unit = {},
    presetViewModel: PresetViewModel = koinViewModel(),
    worldBookViewModel: WorldBookViewModel = koinViewModel(),
    regexGroupViewModel: RegexGroupViewModel = koinViewModel(),
) {
    // 默认第一位 = 预设（用户令）
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // 顶栏「+」= 当前页签自己的新建（用户令：三个页面都有新建，入口就在右上角）。
    // **按页签分令牌**：只有被点的那一段 +1，另两段恒收 0 ⇒ 不会串开对方的新建弹窗。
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
        horizontalPadding = true,
        // 横拖翻页：三个 Host 都是纯列表（预设 / 世界书 / 正则组），
        // 条目编辑是独立整页、不在本 Pager 里 ⇒ 满足手势仲裁红线。
        swipeable = true,
    ) { animatedTab ->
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
