package com.mine.mio.feature.preset.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorDropdownField
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.preset.PresetEntryUiState
import com.mine.mio.feature.preset.R

// 只读横幅圆角（标记条目横幅 12dp）
private val BannerCorner = 12.dp

// 标记条目只读横幅：接入标准 SurfaceSlot.Badge 槽位与骨相圆角曲率 + 提示文案
@Composable
private fun ReadOnlyBanner(modifier: Modifier = Modifier) {
    val bannerShape = LocalMioStyleKit.current.shapes.shapeFor(BannerCorner)
    val badgeStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Badge, null)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(badgeStyle, bannerShape)
            .clip(bannerShape)
            .padding(Dimens.spacingM),
    ) {
        Text(
            text = stringResource(R.string.preset_entry_readonly),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        )
    }
}

// 基础页签：名称 + 注入内容（多行，marker 槽显示内置占位提示）
@Composable
internal fun EntryBasicTab(
    uiState: PresetEntryUiState,
    onNameChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        if (uiState.marker) {
            ReadOnlyBanner()
        }
        EditorTextField(
            label = stringResource(R.string.preset_field_name),
            value = uiState.name,
            onValueChange = onNameChange,
            readOnly = uiState.marker,
        )
        EditorTextField(
            label = stringResource(R.string.preset_field_content),
            value = uiState.content,
            onValueChange = onContentChange,
            minLines = 6,
            placeholder = builtinPlaceholder(uiState.identifier),
            readOnly = uiState.marker,
        )
    }
}

// 激活页签：注入角色 / 注入位置下拉 + 注入深度 / 注入顺序数字草稿
@Composable
internal fun EntryActivationTab(
    uiState: PresetEntryUiState,
    onRoleChange: (String) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onOrderTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val roleOptions = listOf(
        "system" to stringResource(R.string.preset_role_system),
        "developer" to stringResource(R.string.preset_role_developer),
        "user" to stringResource(R.string.preset_role_user),
        "assistant" to stringResource(R.string.preset_role_assistant),
    )
    // 注入位置（ST injection_position）：0=相对 1=对话内
    val positionOptions = listOf(
        "0" to stringResource(R.string.preset_position_relative),
        "1" to stringResource(R.string.preset_position_in_chat),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        if (uiState.marker) {
            ReadOnlyBanner()
        }
        EditorDropdownField(
            label = stringResource(R.string.preset_field_role),
            valueKey = uiState.role,
            options = roleOptions,
            onValueChange = onRoleChange,
            enabled = !uiState.marker,
        )
        EditorDropdownField(
            label = stringResource(R.string.preset_field_position),
            valueKey = uiState.injectionPosition.toString(),
            options = positionOptions,
            onValueChange = { key -> onPositionChange(key.toInt()) },
            enabled = !uiState.marker,
        )
        EditorTextField(
            label = stringResource(R.string.preset_field_depth),
            value = uiState.injectionDepthText,
            onValueChange = onDepthTextChange,
            readOnly = uiState.marker,
            keyboardType = KeyboardType.Number,
        )
        EditorTextField(
            label = stringResource(R.string.preset_field_order),
            value = uiState.injectionOrderText,
            onValueChange = onOrderTextChange,
            readOnly = uiState.marker,
            keyboardType = KeyboardType.Number,
        )
    }
}

// marker 槽位的内置占位提示：identifier 小写匹配，无匹配返回 null
private fun builtinPlaceholder(identifier: String): String? = when (identifier.lowercase()) {
    "main" -> "{{main}}"
    "dialogueexamples" -> "{{dialogueExamples}}"
    "jailbreak" -> "{{jailbreak}}"
    "chathistory" -> "{{chatHistory}}"
    "chardescription" -> "{{charDescription}}"
    "charpersonality" -> "{{charPersonality}}"
    "scenario" -> "{{scenario}}"
    "personadescription" -> "{{personaDescription}}"
    else -> null
}

@Preview(showBackground = true)
@Composable
private fun PresetEntryTabsPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            EntryBasicTab(
                uiState = PresetEntryUiState(name = "越狱", content = "在此写入越狱提示词……"),
                onNameChange = {},
                onContentChange = {},
            )
            EntryActivationTab(
                uiState = PresetEntryUiState(role = "system", injectionPosition = 1),
                onRoleChange = {},
                onPositionChange = {},
                onDepthTextChange = {},
                onOrderTextChange = {},
            )
        }
    }
}
