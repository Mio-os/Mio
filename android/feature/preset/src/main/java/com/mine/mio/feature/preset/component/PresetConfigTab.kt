package com.mine.mio.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.preset.R
import com.mine.mio.core.designsystem.component.MioSwitch
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 「配置」页签：预设名称 + 压缩系统消息开关。
@Composable
internal fun PresetConfigTab(
    name: String,
    onNameChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    squashSystemMessages: Boolean = false,
    onSquashChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = LocalSettingsTabsTopInset.current,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        EditorTextField(
            label = stringResource(R.string.preset_name_field),
            value = name,
            onValueChange = onNameChange,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.preset_config_squash), modifier = Modifier.weight(1f))
            MioSwitch(checked = squashSystemMessages, onCheckedChange = onSquashChange)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetConfigTabPreview() {
    MioTheme {
        PresetConfigTab(
            name = "默认预设",
            onNameChange = {},
        )
    }
}
