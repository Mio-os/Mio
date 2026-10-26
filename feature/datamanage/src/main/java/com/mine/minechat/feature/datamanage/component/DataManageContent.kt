package com.mine.minechat.feature.datamanage.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.datamanage.R

@Composable
internal fun DataManageScreenContent(
    onBack: () -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.datamanage_title),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.datamanage_title)) }) {
            settingsEntryItem(
                onClick = onExportClick,
                icon = AppIcons.Datamanage_Export,
                headlineRes = R.string.datamanage_export,
                supportingRes = R.string.datamanage_export_desc,
            )
            settingsEntryItem(
                onClick = onImportClick,
                icon = AppIcons.Datamanage_Import,
                headlineRes = R.string.datamanage_import,
                supportingRes = R.string.datamanage_import_desc,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DataManageScreenPreview() {
    MineChatTheme {
        DataManageScreenContent(
            onBack = {},
            onExportClick = {},
            onImportClick = {},
        )
    }
}