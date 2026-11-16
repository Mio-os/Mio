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
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BindingBubble
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.preset.R

// 「配置」页签：预设名称 + 预设正则脚本入口卡 + 其他设置（压缩系统消息开关）
@Composable
internal fun PresetConfigTab(
    name: String,
    onNameChange: (String) -> Unit,
    regexCount: Int,
    onNavigateToRegexList: () -> Unit,
    modifier: Modifier = Modifier,
    regexGroups: List<RegexGroup> = emptyList(),
    regexGroupIds: List<String> = emptyList(),
    onToggleRegexGroup: (String) -> Unit = {},
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val groupTitle = stringResource(R.string.preset_config_regex_groups)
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
        BindingBubble(
            title = groupTitle,
            boundName = regexGroupIds.joinToString("、") { id -> regexGroups.firstOrNull { it.id == id }?.name ?: id }
                .ifEmpty { null },
            noneText = stringResource(R.string.preset_config_regex_empty),
            onClick = { pickerOpen = true },
        )
        RegexEntryCard(regexCount = regexCount, onClick = onNavigateToRegexList)
    }
    if (pickerOpen) {
        val options = regexGroups.map { OptionPickerItem(it.id, it.name) }
        val missing = regexGroupIds.filter { id -> regexGroups.none { it.id == id } }
        SingleOptionPickerDialog(
            title = groupTitle,
            options = options + missing.map { OptionPickerItem(it, it) },
            selectedId = null,
            selectedIds = regexGroupIds.toSet(),
            onSelect = onToggleRegexGroup,
            onDismiss = { pickerOpen = false },
        )
    }
}

// 预设正则脚本入口卡：标题 + 条数摘要 + 管理按钮，整卡可点
@Composable
private fun RegexEntryCard(regexCount: Int, onClick: () -> Unit) {
    // 填充归 surface 收口（surfaceContainerHigh 纯色槽）
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), MaterialTheme.shapes.medium),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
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
                    color = MaterialTheme.textColors.tertiary,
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
            regexCount = 3,
            onNavigateToRegexList = {},
        )
    }
}
