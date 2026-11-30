package com.mine.mio.feature.preset.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.icon.AppIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.preset.R

// 「配置」页签：预设名称 + 预设正则脚本入口卡 + 其他设置（压缩系统消息开关）
@Composable
internal fun PresetConfigTab(
    name: String,
    onNameChange: (String) -> Unit,
    regexCount: Int,
    onNavigateToRegexList: () -> Unit,
    modifier: Modifier = Modifier,
    squashSystemMessages: Boolean = false,
    onSquashChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.pageSideInset, end = Dimens.pageSideInset, top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.preset_name_field),
            value = name,
            onValueChange = onNameChange,
        )
        EntityCard(
            title = stringResource(R.string.preset_config_regex_card),
            subtitle = stringResource(R.string.preset_config_regex_count, regexCount),
            leading = {
                Icon(
                    imageVector = AppIcons.Settings_Regex,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            trailing = {
                ValuePill(text = stringResource(R.string.preset_config_regex_manage))
            },
            onClick = onNavigateToRegexList,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.preset_config_squash), modifier = Modifier.weight(1f))
            Switch(checked = squashSystemMessages, onCheckedChange = onSquashChange)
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
            regexCount = 3,
            onNavigateToRegexList = {},
        )
    }
}
