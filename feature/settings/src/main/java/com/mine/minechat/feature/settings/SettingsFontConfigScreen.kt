package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.feature.settings.component.CustomFontList
import com.mine.minechat.feature.settings.component.PresetFontButtonGroup
import org.koin.androidx.compose.koinViewModel

private val sectionSpacing = 8.dp
private val presetTitleInset = 4.dp
private val presetCorner = 20.dp
private val addIconSize = 18.dp
private val addLabelSpacing = 4.dp

// 字体配置页：预设字体网格 + 自定义字体组列表 + 新建入口
@Composable
fun SettingsFontConfigScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onCreateClick: () -> Unit = {},
    onEditClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var deletingGroup by remember { mutableStateOf<CustomFontGroup?>(null) }

    SettingsFontConfigScreenContent(
        uiState = uiState,
        onBack = onBack,
        onFontSelect = viewModel::onFontGroupSelect,
        onCreateClick = onCreateClick,
        onEditClick = onEditClick,
        onDeleteRequest = { deletingGroup = it },
    )

    // 删除自定义字体组确认弹窗
    deletingGroup?.let { group ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.settings_font_delete_title),
            message = stringResource(R.string.settings_font_delete_message),
            onDismiss = { deletingGroup = null },
            onConfirm = {
                viewModel.onDeleteCustomFontGroup(group)
                deletingGroup = null
            },
        )
    }
}

// 页面主体：骨架分发，预设区 / 自定义标题行 / 自定义列表各为私有子件
@Composable
private fun SettingsFontConfigScreenContent(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onFontSelect: (String) -> Unit,
    onCreateClick: () -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomFontGroup) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_sub_font),
        onBack = onBack,
    ) {
        Spacer(modifier = Modifier.height(sectionSpacing))
        FontPresetSection(fontGroupId = uiState.fontGroupId, onFontSelect = onFontSelect)
        CustomFontHeaderRow(onCreateClick = onCreateClick)
        CustomFontList(
            customFontGroups = uiState.customFontGroups,
            selectedFontGroupId = uiState.fontGroupId,
            onFontSelect = onFontSelect,
            onEditClick = onEditClick,
            onDeleteRequest = onDeleteRequest,
        )
    }
}

// 预设字体区块：小标题 + 圆角容器内的字体按钮网格
@Composable
private fun FontPresetSection(
    fontGroupId: String,
    onFontSelect: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_preset_font),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.textColors.link,
        modifier = Modifier.padding(start = presetTitleInset, bottom = sectionSpacing),
    )
    // 填充归 surface 收口（surfaceBright 纯色槽）
    val previewShape = RoundedCornerShape(presetCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(previewShape)
            .surface(solidStyle(SchemeColorSlot.SurfaceBright), previewShape),
    ) {
        PresetFontButtonGroup(
            fontGroupId = fontGroupId,
            modifier = Modifier.fillMaxWidth(),
            onChangeFont = onFontSelect,
        )
    }
}

// 自定义字体区块头：小标题 + 右侧「新建」按钮
@Composable
private fun CustomFontHeaderRow(onCreateClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.settings_custom_font),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
        )
        FilledTonalButton(onClick = onCreateClick) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(addIconSize))
            Spacer(Modifier.width(addLabelSpacing))
            Text(stringResource(R.string.settings_add_theme))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsFontConfigScreenPreview() {
    MineChatTheme {
        SettingsFontConfigScreenContent(
            uiState = SettingsUiState(
                fontGroupId = "custom-1",
                customFontGroups = listOf(
                    CustomFontGroup(
                        id = "custom-1",
                        name = "我的字体",
                        latinPath = "latin.ttf",
                        cjkPath = "cjk.ttf",
                    ),
                    CustomFontGroup(
                        id = "custom-2",
                        name = "",
                        cjkPath = "serif.otf",
                    ),
                ),
            ),
            onBack = {},
            onFontSelect = {},
            onCreateClick = {},
            onEditClick = {},
            onDeleteRequest = {},
        )
    }
}
