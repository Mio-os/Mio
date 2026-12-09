package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvDetailUiState

// 工作区详情「配置」页签：名称 + 真实工作目录 + 工作区记忆。
// 容器工具链为 Android 全局共享（已移至列表页顶部），工作区拓展开关已移除。
@Composable
internal fun WorkEnvConfigTab(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onMemoryClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val topInset = LocalSettingsTabsTopInset.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset + Dimens.spacingM, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        CardGroup(title = { Text(stringResource(R.string.workenv_config_section)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.workenv_name_label)) },
                supportingContent = {
                    EditorTextField(
                        label = stringResource(R.string.workenv_name_label),
                        value = uiState.name,
                        onValueChange = onNameChange,
                    )
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.workenv_dir_label)) },
                supportingContent = {
                    WideCapsule(
                        text = uiState.hostPath.ifBlank { null },
                        noneText = stringResource(R.string.workenv_dir_private_default),
                        leadingIcon = AppIcons.Workenv_Folder,
                    )
                },
            )
            item(
                onClick = onMemoryClick,
                leadingContent = {
                    Icon(
                        imageVector = AppIcons.Settings_Memory,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconMedium),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                headlineContent = { Text(stringResource(R.string.workenv_memory_title)) },
                supportingContent = { Text(stringResource(R.string.workenv_memory_desc)) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabPreview() {
    MioTheme {
        WorkEnvConfigTab(
            uiState = WorkEnvDetailUiState(
                envId = "env-1",
                name = "测试工作区",
                hostPath = "/storage/emulated/0/Projects/Demo",
            ),
            onNameChange = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
