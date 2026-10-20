package com.mine.minechat.feature.datamanage.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.datamanage.DataManageUiState
import com.mine.minechat.feature.datamanage.R

@Composable
internal fun DataManageScreenContent(
    state: DataManageUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.datamanage_title),
        onBack = onBack,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    ) {
        CardGroup(title = { Text(stringResource(R.string.datamanage_title)) }) {
            settingsEntryItem(
                onClick = onExportClick,
                icon = AppIcons.Workenv_Export,
                headlineRes = R.string.datamanage_export,
                supportingRes = R.string.datamanage_export_desc,
            )
            settingsEntryItem(
                onClick = onImportClick,
                icon = AppIcons.Settings_DataUsage,
                headlineRes = R.string.datamanage_import,
                supportingRes = R.string.datamanage_import_desc,
            )
        }
        CardGroup(title = { Text(stringResource(R.string.datamanage_scope_title)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_scope_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_scope_desc)) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_version_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_version_desc)) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.datamanage_system_title)) },
                supportingContent = { Text(stringResource(R.string.datamanage_system_desc)) },
            )
            state.lastReport?.let { report ->
                item(
                    headlineContent = { Text(stringResource(R.string.datamanage_last_report, report.message)) },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DataManageScreenPreview() {
    MineChatTheme {
        DataManageScreenContent(
            state = DataManageUiState(loading = false),
            snackbarState = remember { AppSnackbarState() },
            onBack = {},
            onExportClick = {},
            onImportClick = {},
        )
    }
}