package com.mine.minechat.feature.preset

import androidx.compose.runtime.Composable
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.preset.component.PresetListHost
import org.koin.androidx.compose.koinViewModel

// 预设列表页薄壳：逻辑全在 PresetListHost，本壳只做 VM 注入
@Composable
fun PresetScreen(
    viewModel: PresetViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onPresetClick: (TavernPreset) -> Unit = {},
) {
    PresetListHost(
        viewModel = viewModel,
        onPresetClick = onPresetClick,
        onBack = onBack,
    )
}