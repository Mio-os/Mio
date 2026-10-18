package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.R

/**
 * 助手绑定工作环境弹窗（本页私有，照 [KnowledgeBindDialog] 逐形复刻）：
 * 单选列表，首项「不绑定」= 解绑（envId ""）。选中即生效并关闭（ViewModel 即时 upsert）。
 * 候选行 = 公共 [EntityOptionRow]（首字头像 + 名称 + 行尾单选圆圈，统一绑定行）。
 */
@Composable
internal fun WorkEnvBindDialog(
    workEnvs: List<WorkEnv>,
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_assistant_workenv_bind)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                EntityOptionRow(
                    name = stringResource(R.string.tools_assistant_workenv_bind_none),
                    selected = currentId.isBlank(),
                    onClick = { onSelect("") },
                )
                workEnvs.forEach { env ->
                    EntityOptionRow(
                        name = env.name,
                        selected = env.id == currentId,
                        onClick = { onSelect(env.id) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.tools_assistant_workenv_bind_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvBindDialogPreview() {
    MineChatTheme {
        WorkEnvBindDialog(
            workEnvs = listOf(
                WorkEnv(id = "env1", name = "测试区"),
                WorkEnv(id = "env2", name = "长篇企划"),
            ),
            currentId = "env1",
            onSelect = {},
            onDismiss = {},
        )
    }
}
