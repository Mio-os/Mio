package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.R

/** 提供商类型显示名（新建弹窗分段按钮与配置页格式选择共用）。 */
@Composable
internal fun providerTypeName(type: ProviderType): String = when (type) {
    ProviderType.OpenAI -> stringResource(R.string.provider_type_openai)
    ProviderType.Google -> stringResource(R.string.provider_type_google)
    ProviderType.Claude -> stringResource(R.string.provider_type_claude)
}

/** 新建提供商弹窗：上方三个类型分段按钮（只有名字、连在一起、无图标）+ 定型提示 + 下方名称输入，点「创建」完成。
 *  格式**创建即定型**（2026-10-20）：这里的三个按钮是唯一一次选择机会，此后只能删除重建（见 `Provider` KDoc）。 */
@Composable
internal fun ProviderCreateDialog(
    type: ProviderType,
    name: String,
    canSubmit: Boolean,
    onTypeSelect: (ProviderType) -> Unit,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    // 三个类型：公共分段单选行（只有名字，无打勾、选中仅高亮）
                    SegmentedChoiceRow(
                        options = ProviderType.entries,
                        selected = type,
                        onSelect = onTypeSelect,
                        label = { providerTypeName(it) },
                    )
                    // 定型提示：格式事后不可改，别让用户以为是可回头的草稿
                    Text(
                        text = stringResource(R.string.provider_format_fixed_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 名称：公共 EditorTextField（label 浮起，全 App 编辑器同款皮肤）
                EditorTextField(
                    label = stringResource(R.string.provider_name_label),
                    value = name,
                    onValueChange = onNameChange,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.provider_create_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.provider_create_cancel))
            }
        },
    )
}

/**
 * 三点动作弹层（委托公共 EntityActionSheet，2026-09-18 上提归一）：
 * 仅删除（error 红，关弹层后进确认弹窗）；启用开关已收编至详情页配置 TAB（2026-09-18 用户拍板）。
 */
@Composable
internal fun ProviderActionSheet(
    provider: Provider,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = provider.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.provider_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun ProviderCreateDialogPreview() {
    MineChatTheme {
        ProviderCreateDialog(
            type = ProviderType.OpenAI,
            name = "",
            canSubmit = false,
            onTypeSelect = {},
            onNameChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderActionSheetPreview() {
    MineChatTheme {
        ProviderActionSheet(
            provider = Provider("1", "OpenAI", ProviderType.OpenAI),
            onDelete = {},
            onDismiss = {},
        )
    }
}
