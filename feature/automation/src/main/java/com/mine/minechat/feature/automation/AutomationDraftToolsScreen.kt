package com.mine.minechat.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SettingsPage

@Composable
fun AutomationDraftToolsScreen(
    viewModel: AutomationEditorViewModel?,
    onBack: () -> Unit,
    sections: @Composable (List<String>, (String, Boolean) -> Unit) -> Unit,
) {
    BackHandler { onBack() }
    LaunchedEffect(viewModel) {
        if (viewModel == null) onBack()
    }
    SettingsPage(title = stringResource(R.string.automation_tools_label), onBack = onBack) {
        val config = viewModel?.bindingConfig
        if (config != null) sections(config.values.localTools, viewModel::toggleDraftTool)
    }
}
