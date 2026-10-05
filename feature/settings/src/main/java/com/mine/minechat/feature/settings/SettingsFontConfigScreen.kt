package com.mine.minechat.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.feature.settings.component.PresetFontButtonGroup
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.resolveCustomFontFamily
import org.koin.androidx.compose.koinViewModel
import java.io.File

// 自定义字体区块空态提示外边距（页内区块 in-flow 提示，与主题配置页同款；2026-10-02 统一批）
private val SectionHintPadding = 32.dp

/**
 * 字体配置页：上方预设字体网格，下方自定义字体组列表（选中 / 编辑 / 删除）+ 新建入口。
 * 选中字体组 id 落 DataStore；自定义字体组按英文槽+中文槽解析成 FontFamily。
 */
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

    // 删除自定义字体组确认：全项目唯一标准 ConfirmDeleteDialog（原手搭 AlertDialog 已收编，2026-09-18）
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

/**
 * 页面主体（2026-09-26 ④ A批拆包）：本函数只留骨架分发，三块 UI 各自内聚为私有子件
 * （与主题配置页同刀路：预设区 / 自定义标题行 / 自定义列表）。
 */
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
        Spacer(modifier = Modifier.height(8.dp))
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

/** 预设字体区块：小标题 + 圆角容器内的字体按钮网格。 */
@Composable
private fun FontPresetSection(
    fontGroupId: String,
    onFontSelect: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_preset_font),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceBright),
    ) {
        PresetFontButtonGroup(
            fontGroupId = fontGroupId,
            modifier = Modifier.fillMaxWidth(),
            onChangeFont = onFontSelect,
        )
    }
}

/** 自定义字体区块头：小标题 + 右侧「新建」按钮。 */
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
            color = MaterialTheme.colorScheme.primary,
        )
        FilledTonalButton(onClick = onCreateClick) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.settings_add_theme))
        }
    }
}

/** 自定义字体列表：空则居中灰提示，否则每组一张 CardGroup 行（Aa 色块 + 名称 + 槽位摘要 + 编辑/删除）。 */
@Composable
private fun CustomFontList(
    customFontGroups: List<CustomFontGroup>,
    selectedFontGroupId: String,
    onFontSelect: (String) -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomFontGroup) -> Unit,
) {
    if (customFontGroups.isEmpty()) {
        // 页内区块 in-flow 空态提示（上方恒有预设网格/标题行，不适用整页双轴居中标准）：
        // 公共 EmptyStateHint + 外边距保持原观感（2026-10-02 统一批，私有 CenteredEmptyHint 已铲）
        EmptyStateHint(
            text = stringResource(R.string.settings_no_custom_fonts),
            modifier = Modifier.padding(SectionHintPadding),
        )
        return
    }
    customFontGroups.forEach { group ->
        CardGroup {
            item(
                onClick = { onFontSelect(group.id) },
                leadingContent = {
                    CustomFontSwatch(
                        group = group,
                        selected = selectedFontGroupId == group.id,
                    )
                },
                headlineContent = {
                    Text(
                        text = group.name.ifEmpty { stringResource(R.string.settings_unnamed_font) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        text = groupSlotSummary(group),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onEditClick(group.id) }) {
                            Icon(AppIcons.Settings_Edit, contentDescription = null)
                        }
                        IconButton(onClick = { onDeleteRequest(group) }) {
                            Icon(
                                AppIcons.Settings_Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
        }
    }
}

/** 自定义字体组的前置色块：圆角框内渲染「Aa」合成字体预览，选中加描边。 */
@Composable
private fun CustomFontSwatch(
    group: CustomFontGroup,
    selected: Boolean,
) {
    val fontFamily = remember(group.latinPath, group.cjkPath) {
        resolveCustomFontFamily(group.latinPath, group.cjkPath)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(CustomFontSwatchSize)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            .border(
                width = 2.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            ),
    ) {
        Text(
            text = "Aa",
            fontFamily = fontFamily,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 自定义字体组的槽位摘要：英文 / 中文各显示文件名，便于列表快速辨识。 */
private fun groupSlotSummary(group: CustomFontGroup): String {
    val parts = buildList {
        if (group.latinPath.isNotBlank()) add(File(group.latinPath).name)
        if (group.cjkPath.isNotBlank()) add(File(group.cjkPath).name)
    }
    return if (parts.isEmpty()) "" else parts.joinToString(" · ")
}

// 自定义字体列表项前置色块尺寸（私有，仅本文件使用）
private val CustomFontSwatchSize = 48.dp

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
