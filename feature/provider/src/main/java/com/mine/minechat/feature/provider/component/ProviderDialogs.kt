package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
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
    ProviderType.OpenAIResponses -> stringResource(R.string.provider_type_openai_responses)
    ProviderType.Google -> stringResource(R.string.provider_type_google)
    ProviderType.Claude -> stringResource(R.string.provider_type_claude)
}

/**
 * 新建**第二步**：名称弹窗（格式已在底部弹层选定，这里只取名 + 回显所选格式）。
 * 格式**创建即定型**：选中即定案，此后只能删除重建（见 `Provider` KDoc）。
 */
@Composable
internal fun ProviderCreateDialog(
    type: ProviderType,
    name: String,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                // 所选格式回显（只读）：让用户确认自己刚选的是哪一档，避免「Chat Completions / Responses」选错
                ReadOnlyFieldRow(
                    label = stringResource(R.string.provider_format_label),
                    value = providerTypeName(type),
                )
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
 * 三点动作弹层：
 * 仅删除（error 红，关弹层后进确认弹窗）；启用开关已收编至详情页配置 TAB。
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
