package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.feature.chat.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val resultSheetMaxBodyHeight = 420.dp
private val resultCardCorner = 14.dp
private val resultIconSize = 18.dp
private val resultBodyPadding = 14.dp
private val resultBottomPadding = 24.dp
private const val shortReplyMaxChars = 64

// 命令面板触发后的回执负载（多行回执走弹层展示，零对话历史污染、零 Token 消耗）。
internal data class SlashCommandReplyState(
    val commandName: String,
    val content: String,
)

// 聊天页斜杠命令宿主状态：草稿以 `/` 开头时按需拉取全量命令（内置/插件/技能），点击条目后显式触发执行。
internal class SlashCommandHostState(
    val commands: List<SlashCommand>,
    val reply: SlashCommandReplyState?,
    val onTrigger: (SlashCommand, String) -> Unit,
    val onDismissReply: () -> Unit,
)

@Composable
internal fun rememberSlashCommandHostState(
    registry: SlashCommandRegistry?,
    draft: String,
    sessionId: String?,
    assistantId: String,
    modelId: String,
    onClearDraft: () -> Unit,
    onSendExpanded: (String) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
    onReloadSession: () -> Unit,
): SlashCommandHostState {
    val scope = rememberCoroutineScope()
    var commands by remember { mutableStateOf<List<SlashCommand>>(emptyList()) }
    var reply by remember { mutableStateOf<SlashCommandReplyState?>(null) }
    val slashActive = draft.startsWith('/') && !draft.contains('\n')

    LaunchedEffect(registry, slashActive) {
        if (registry == null || !slashActive) return@LaunchedEffect
        commands = withContext(Dispatchers.IO) { runCatching { registry.listAll() }.getOrDefault(emptyList()) }
    }

    val onTrigger: (SlashCommand, String) -> Unit = { command, args ->
        onClearDraft()
        scope.launch {
            val rawInput = if (args.isBlank()) "/${command.name}" else "/${command.name} $args"
            val ctx = SlashCommandContext(
                sessionId = sessionId.orEmpty(),
                assistantId = assistantId,
                modelId = modelId,
                args = args,
                rawInput = rawInput,
                turn = null,
            )
            val result = try {
                withContext(Dispatchers.IO) { command.execute(ctx) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onError(t.message ?: "命令 /${command.name} 执行失败")
                return@launch
            }
            when (result) {
                is SlashCommandResult.Reply -> {
                    if (command.name == "compact") onReloadSession()
                    val clean = result.text.trim()
                    if (!clean.contains('\n') && clean.length <= shortReplyMaxChars) {
                        onNotice(clean)
                    } else {
                        reply = SlashCommandReplyState(command.name, clean)
                    }
                }
                is SlashCommandResult.ExpandPrompt -> {
                    val merged = (result.promptAdditions + result.inputText)
                        .filter { it.isNotBlank() }
                        .joinToString("\n\n")
                    if (merged.isNotBlank()) onSendExpanded(merged)
                }
                SlashCommandResult.Pass -> Unit
            }
        }
    }

    return SlashCommandHostState(
        commands = commands,
        reply = reply,
        onTrigger = onTrigger,
        onDismissReply = { reply = null },
    )
}

// 多行命令回执底部弹层：支持全文选择与一键复制，不污染会话历史。
@Composable
internal fun SlashCommandResultSheet(
    reply: SlashCommandReplyState?,
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit = {},
) {
    if (reply == null) return
    val clipboard = LocalClipboardManager.current
    val copiedHint = stringResource(R.string.chat_slash_result_copied)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SlashCommandResultBody(
            reply = reply,
            onCopy = {
                clipboard.setText(AnnotatedString(reply.content))
                onCopied(copiedHint)
            },
            onClose = onDismiss,
        )
    }
}

@Composable
private fun SlashCommandResultBody(
    reply: SlashCommandReplyState,
    onCopy: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset)
            .padding(bottom = resultBottomPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Icon(
                imageVector = AppIcons.Workenv_Shell,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(resultIconSize),
            )
            Text(
                text = "/${reply.commandName}",
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.textColors.primary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = AppIcons.Chat_CopyOutline,
                    contentDescription = stringResource(R.string.chat_slash_result_copy),
                    modifier = Modifier.size(resultIconSize),
                )
            }
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.chat_slash_result_close))
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(resultCardCorner),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            SelectionContainer {
                Text(
                    text = reply.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = resultSheetMaxBodyHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(resultBodyPadding),
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 380)
@Composable
private fun SlashCommandResultBodyPreview() {
    MioTheme {
        SlashCommandResultBody(
            reply = SlashCommandReplyState(
                commandName = "status",
                content = "### 会话状态\n- 模型：GPT-5\n- 权限档位：GUARDED\n- 历史消息：12 条",
            ),
            onCopy = {},
            onClose = {},
        )
    }
}
