package com.mine.mio.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.preset.PresetViewModel
import com.mine.mio.feature.preset.component.PresetListHost
import com.mine.mio.feature.regex.RegexGroupViewModel
import com.mine.mio.feature.regex.component.RegexGroupListHost
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 「提示注入」页：合并预设 / 显示正则为双页签（世界书已退役）。
@Composable
fun PromptInjectionScreen(
    onBack: () -> Unit = {},
    onPresetClick: (TavernPreset) -> Unit = {},
    onGroupClick: (String) -> Unit = {},
    presetViewModel: PresetViewModel = koinViewModel(),
    regexGroupViewModel: RegexGroupViewModel = koinViewModel(),
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var presetToken by rememberSaveable { mutableIntStateOf(0) }
    var regexToken by rememberSaveable { mutableIntStateOf(0) }

    SettingsTabsPage(
        title = stringResource(com.mine.mio.R.string.settings_prompt_injection),
        onBack = onBack,
        topBarActions = {
            MioIconButton(
                onClick = {
                    if (tab == 0) presetToken++ else regexToken++
                },
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(com.mine.mio.R.string.prompt_add),
                )
            }
        },
        tabs = listOf(
            stringResource(com.mine.mio.R.string.prompt_tab_preset),
            stringResource(com.mine.mio.R.string.prompt_tab_regex),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
    ) { animatedTab ->
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                .padding(top = MaterialTheme.mioSpacing.m),
        ) {
            if (animatedTab == 0) {
                PresetListHost(
                    viewModel = presetViewModel,
                    onPresetClick = onPresetClick,
                    onBack = null,
                    embedded = true,
                    createToken = presetToken,
                )
            } else {
                RegexGroupListHost(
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
