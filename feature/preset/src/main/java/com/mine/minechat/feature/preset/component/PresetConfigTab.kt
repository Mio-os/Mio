package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.feature.preset.R

/**
 * 详情页「配置」页签（MR ConfigTab L970-1129 的产品裁剪版）：预设元数据三块——
 * **预设名称**（2026-10-07 批二自条目页签名称头迁入第一位——本页签 = 元数据总管：
 * 名称 / 正则脚本 / 其他设置；条目页签从此纯条目管理）
 * + 「预设正则脚本」入口卡（条数摘要 + 管理 → 预设级正则列表页，版式对齐 MR L1045-1075）
 * + 其他设置（压缩系统消息开关，自「参数」页签迁入归队）。
 * MR 的命名行为/续写预填充/函数调用/内联媒体不做（见 PresetModelParams KDoc 裁剪面）。
 */
@Composable
internal fun PresetConfigTab(
    name: String,
    onNameChange: (String) -> Unit,
    params: PresetModelParams,
    onParamsChange: (PresetModelParams) -> Unit,
    regexCount: Int,
    onNavigateToRegexList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.pageSideInset, end = Dimens.pageSideInset, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.preset_name_field),
            value = name,
            onValueChange = onNameChange,
        )
        RegexEntryCard(regexCount = regexCount, onClick = onNavigateToRegexList)
        ParamCard(title = stringResource(R.string.preset_config_group_other)) {
            Column(modifier = Modifier.padding(top = Dimens.spacingS)) {
                Text(
                    text = stringResource(R.string.preset_config_squash_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FormRow(label = stringResource(R.string.preset_config_squash)) {
                    Switch(
                        checked = params.squashSystemMessages == true,
                        onCheckedChange = { on -> onParamsChange(params.copy(squashSystemMessages = on)) },
                        colors = editorSwitchColors(),
                    )
                }
            }
        }
    }
}

/** 预设正则脚本入口卡：标题 + 条数摘要 + 管理按钮，整卡可点。 */
@Composable
private fun RegexEntryCard(regexCount: Int, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(Dimens.spacingL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.preset_config_regex_card),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.preset_config_regex_count, regexCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            TextButton(onClick = onClick) {
                Text(stringResource(R.string.preset_config_regex_manage))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetConfigTabPreview() {
    MineChatTheme {
        PresetConfigTab(
            name = "默认预设",
            onNameChange = {},
            params = PresetModelParams(squashSystemMessages = true),
            onParamsChange = {},
            regexCount = 3,
            onNavigateToRegexList = {},
        )
    }
}
