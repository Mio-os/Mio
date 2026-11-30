package com.mine.mio.feature.chat.component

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
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.feature.chat.R

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val commandMaxHeight = 200.dp
private val titleIconSize = 20.dp

// 展示当前根会话的工具审批（支持单次放行、会话级命令前缀记住与高危风险警示）。
@Composable
internal fun ShellApprovalDialog(
    request: ToolApprovalRequest,
    onDecision: (allow: Boolean, rememberPattern: String?) -> Unit,
) {
    val rememberOption = request.rememberOption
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
                Text(stringResource(R.string.chat_tool_approval_title))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.chat_tool_approval_session, request.sessionId, request.toolName))
                request.riskWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                    Text(
                        text = warning,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.danger,
                    )
                }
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
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                if (rememberOption != null) {
                    TextButton(onClick = { onDecision(true, rememberOption.pattern) }) {
                        Text(rememberOption.label)
                    }
                }
                TextButton(onClick = { onDecision(true, null) }) {
                    Text(stringResource(R.string.chat_shell_allow_once))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onDecision(false, null) }) {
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
    MioTheme {
        ShellApprovalDialog(
            request = ToolApprovalRequest(
                id = "req-1",
                sessionId = "session-1",
                toolName = "workenv_shell",
                displayText = "./gradlew :core:workenv:test",
                rememberOption = ApprovalRememberOption("./gradlew:*", "本会话允许 ./gradlew"),
            ),
            onDecision = { _, _ -> },
        )
    }
}
