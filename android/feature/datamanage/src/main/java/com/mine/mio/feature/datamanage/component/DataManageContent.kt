package com.mine.mio.feature.datamanage.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.datamanage.R

@Composable
internal fun DataManageScreenContent(
    onBack: () -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    SettingsPage(
        title = stringResource(R.string.datamanage_title),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.datamanage_title)) }) {
            settingsEntryItem(
                onClick = onExportClick,
                icon = iconPack.resolve(MioIconKey.DatamanageExport),
                headlineRes = R.string.datamanage_export,
                supportingRes = R.string.datamanage_export_desc,
            )
            settingsEntryItem(
                onClick = onImportClick,
                icon = iconPack.resolve(MioIconKey.Import),
                headlineRes = R.string.datamanage_import,
                supportingRes = R.string.datamanage_import_desc,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DataManageScreenPreview() {
    MioTheme {
        DataManageScreenContent(
            onBack = {},
            onExportClick = {},
            onImportClick = {},
        )
    }
}