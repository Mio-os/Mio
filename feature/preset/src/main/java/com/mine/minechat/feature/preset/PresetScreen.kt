package com.mine.minechat.feature.preset

import androidx.compose.runtime.Composable
import com.mine.minechat.feature.preset.component.PresetListHost
import org.koin.androidx.compose.koinViewModel

/**
 * 预设列表页（全局唯一入口）：**逻辑全在 [PresetListHost]**（M4 聚合页抽取，
 * 独立页与「提示注入」页签共用同一份 VM/弹层/SAF 逻辑），本壳只做 VM 注入。
 */
@Composable
fun PresetScreen(
    viewModel: PresetViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onPresetClick: (String) -> Unit = {},
) {
    PresetListHost(
        viewModel = viewModel,
        onPresetClick = onPresetClick,
        onBack = onBack,
    )
}