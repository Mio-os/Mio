package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import com.mine.minechat.feature.chat.R

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val commandMaxHeight = 200.dp
private val titleIconSize = 20.dp

// workenv_shell 审批弹窗：消费审批闸门 pending 队首，供聊天页展示命令原文并让用户三选一
//（放行此条 / 放行本会话 / 拒绝）；无状态，只收判定回调。
@Composable
internal fun ShellApprovalDialog(
    request: ToolApprovalRequest,
    onDecision: (ToolApprovalDecision) -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Icon(
                    imageVector = AppIcons.Workenv_Shell,
                    contentDescription = null,
                    modifier = Modifier.size(titleIconSize),
                )
                Text(stringResource(R.string.chat_shell_approval_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.chat_shell_approval_message))
                SelectionContainer {
                    Text(
                        text = request.displayText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .heightIn(max = commandMaxHeight)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onDecision(ToolApprovalDecision.ALLOW_PROCESS) }) {
                    Text(stringResource(R.string.chat_shell_allow_process))
                }
                TextButton(onClick = { onDecision(ToolApprovalDecision.ALLOW) }) {
                    Text(stringResource(R.string.chat_shell_allow_once))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onDecision(ToolApprovalDecision.DENY) }) {
                Text(
                    stringResource(R.string.chat_shell_deny),
                    color = MaterialTheme.textColors.danger,
                )
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ShellApprovalDialogPreview() {
    MineChatTheme {
        ShellApprovalDialog(
            request = ToolApprovalRequest(
                id = "req-1",
                envId = "env-1",
                toolName = "workenv_shell",
                displayText = "apk add --no-cache python3 && python3 -V",
                createdAt = 0L,
            ),
            onDecision = {},
        )
    }
}
