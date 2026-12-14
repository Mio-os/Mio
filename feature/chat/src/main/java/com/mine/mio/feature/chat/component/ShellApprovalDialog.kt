package com.mine.mio.feature.chat.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.FocuslessScrimDialog
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.feature.chat.R

private val ApprovalCardCorner = 20.dp
private val ApprovalCardMaxWidth = 340.dp
private const val ApprovalCardWidthFraction = 0.88f
private val ApprovalCodeCorner = 12.dp
private val ApprovalCommandMaxHeight = 180.dp
private val ApprovalTitleIconSize = 20.dp

// 命令授权居中浮窗（套无焦点遮罩壳 FocuslessScrimDialog）：
// - 正在打字时弹出绝不抢焦点、不收软键盘，卡片自动居中于键盘上方可视区；
// - 按钮统一精简为左右等宽单行两态：「拒绝」/「允许本次」，绝不动态拼命令前缀导致换行。
@Composable
internal fun ShellApprovalDialog(
    request: ToolApprovalRequest,
    onDecision: (allow: Boolean, rememberPattern: String?) -> Unit,
) {
    BackHandler(enabled = true) {}
    FocuslessScrimDialog(
        onDismiss = {},
        dismissOnScrimClick = false,
    ) {
        ShellApprovalCard(request = request, onDecision = onDecision)
    }
}

@Composable
private fun ShellApprovalCard(
    request: ToolApprovalRequest,
    onDecision: (allow: Boolean, rememberPattern: String?) -> Unit,
) {
    AppDialogSurface(
        modifier = Modifier
            .fillMaxWidth(ApprovalCardWidthFraction)
            .widthIn(max = ApprovalCardMaxWidth),
        shape = RoundedCornerShape(ApprovalCardCorner),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Icon(
                    imageVector = AppIcons.Workenv_Shell,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(ApprovalTitleIconSize),
                )
                Text(
                    text = stringResource(R.string.chat_tool_approval_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            request.riskWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(ApprovalCodeCorner),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                SelectionContainer {
                    Text(
                        text = request.displayText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.textColors.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = ApprovalCommandMaxHeight)
                            .verticalScroll(rememberScrollState())
                            .padding(Dimens.spacingM),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                OutlinedButton(
                    onClick = { onDecision(false, null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.chat_shell_deny),
                        color = MaterialTheme.textColors.danger,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = { onDecision(true, null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.chat_shell_allow_once),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ShellApprovalDialogPreview() {
    MioTheme {
        ShellApprovalCard(
            request = ToolApprovalRequest(
                id = "req-1",
                sessionId = "session-1",
                toolName = "workenv_shell",
                displayText = "./gradlew :core:workenv:test",
                riskWarning = null,
            ),
            onDecision = { _, _ -> },
        )
    }
}
