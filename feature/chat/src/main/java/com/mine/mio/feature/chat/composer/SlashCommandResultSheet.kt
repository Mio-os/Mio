package com.mine.mio.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.component.FocuslessScrimDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val overlayCorner = 24.dp
private val overlayMaxWidth = 348.dp
private const val overlayWidthFraction = 0.9f
private val overlayMaxBodyHeight = 400.dp
private val overlayHeaderHorizontal = 16.dp
private val overlayHeaderVertical = 12.dp
private val overlayActionButtonSize = 32.dp
private val overlayIconSize = 18.dp
private val overlayRowHorizontal = 16.dp
private val overlayRowVertical = 10.dp
private val overlayChevronSize = 16.dp
private val overlayKvHorizontal = 16.dp
private val overlayKvVertical = 8.dp
private val overlayEmptyHeight = 120.dp
private const val overlayDividerAlpha = 0.45f
private const val shortReplyMaxChars = 64

// 聊天页斜杠命令宿主状态：草稿以 `/` 开头时按需拉取全量命令（内置/插件/技能），点击条目后显式触发执行。
internal class SlashCommandHostState(
    val commands: List<SlashCommand>,
    val overlay: SlashCommandOverlayState?,
    val onTrigger: (SlashCommand, String) -> Unit,
    val onDismissOverlay: () -> Unit,
)

@Composable
internal fun rememberSlashCommandHostState(
    registry: SlashCommandRegistry?,
    draft: String,
    sessionId: String?,
    assistantId: String,
    modelId: String,
    permissions: PermissionControls? = null,
    onClearDraft: () -> Unit,
    onSendExpanded: (String) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
    onReloadSession: () -> Unit,
): SlashCommandHostState {
    val scope = rememberCoroutineScope()
    var commands by remember { mutableStateOf<List<SlashCommand>>(emptyList()) }
    var overlay by remember { mutableStateOf<SlashCommandOverlayState?>(null) }
    val slashActive = draft.startsWith('/') && !draft.contains('\n')

    LaunchedEffect(registry, slashActive) {
        if (registry == null || !slashActive) return@LaunchedEffect
        commands = withContext(Dispatchers.IO) { runCatching { registry.listAll() }.getOrDefault(emptyList()) }
    }

    val onTrigger: (SlashCommand, String) -> Unit = { command, args ->
        onClearDraft()
        val trimmedArgs = args.trim()
        when {
            // 无参 `/mode` 直接弹权限三选一面板；带参数则走命令直切不弹窗。
            command.name == "mode" && trimmedArgs.isEmpty() && permissions != null -> {
                overlay = SlashCommandOverlayState.ModePicker
            }
            command.name == "help" && trimmedArgs.isEmpty() -> {
                scope.launch {
                    val all = withContext(Dispatchers.IO) {
                        runCatching { registry?.listAll() }.getOrNull() ?: commands
                    }
                    overlay = SlashCommandOverlayState.HelpList(all)
                }
            }
            command.name == "skills" && trimmedArgs.isEmpty() -> {
                scope.launch {
                    val all = withContext(Dispatchers.IO) {
                        runCatching { registry?.listAll() }.getOrNull() ?: commands
                    }
                    overlay = SlashCommandOverlayState.SkillList(all.filter { it.source == SlashCommandSource.SKILL })
                }
            }
            else -> {
                overlay = null
                scope.launch {
                    val rawInput = if (trimmedArgs.isBlank()) "/${command.name}" else "/${command.name} $trimmedArgs"
                    val ctx = SlashCommandContext(
                        sessionId = sessionId.orEmpty(),
                        assistantId = assistantId,
                        modelId = modelId,
                        args = trimmedArgs,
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
                                overlay = SlashCommandOverlayState.StructuredReply(command.name, clean)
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
        }
    }

    return SlashCommandHostState(
        commands = commands,
        overlay = overlay,
        onTrigger = onTrigger,
        onDismissOverlay = { overlay = null },
    )
}

// 斜杠命令统一居中浮窗（取代原生 M3 ModalBottomSheet）：无焦点不收键盘、支持返回键与点击遮罩收起。
@Composable
internal fun SlashCommandResultSheet(
    overlay: SlashCommandOverlayState?,
    permissions: PermissionControls? = null,
    onRunCommand: (SlashCommand) -> Unit = {},
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit = {},
) {
    if (overlay == null) return
    val clipboard = LocalClipboardManager.current
    val copiedHint = stringResource(R.string.chat_slash_result_copied)
    BackHandler(onBack = onDismiss)
    FocuslessScrimDialog(onDismiss = onDismiss) {
        SlashCommandOverlayCard(
            overlay = overlay,
            permissions = permissions,
            onRunCommand = onRunCommand,
            onCopy = { text ->
                clipboard.setText(AnnotatedString(text))
                onCopied(copiedHint)
            },
            onClose = onDismiss,
        )
    }
}

@Composable
private fun SlashCommandOverlayCard(
    overlay: SlashCommandOverlayState,
    permissions: PermissionControls?,
    onRunCommand: (SlashCommand) -> Unit,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = overlayDividerAlpha)
    val title = when (overlay) {
        SlashCommandOverlayState.ModePicker -> stringResource(R.string.chat_permission)
        is SlashCommandOverlayState.HelpList -> stringResource(R.string.chat_slash_commands_title)
        is SlashCommandOverlayState.SkillList -> stringResource(R.string.chat_slash_skills_title)
        is SlashCommandOverlayState.StructuredReply -> "/${overlay.commandName}"
    }
    val copyPayload = (overlay as? SlashCommandOverlayState.StructuredReply)?.content

    Surface(
        shape = RoundedCornerShape(overlayCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .widthIn(max = overlayMaxWidth)
            .fillMaxWidth(overlayWidthFraction),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            OverlayHeader(
                title = title,
                monospaceTitle = overlay is SlashCommandOverlayState.StructuredReply,
                onCopy = copyPayload?.let { text -> { onCopy(text) } },
                onClose = onClose,
            )
            HorizontalDivider(color = dividerColor)
            when (overlay) {
                SlashCommandOverlayState.ModePicker -> {
                    if (permissions != null) {
                        Box(modifier = Modifier.padding(vertical = Dimens.spacingXs)) {
                            ConfigBoxPermissionRows(controls = permissions, close = onClose)
                        }
                    }
                }
                is SlashCommandOverlayState.HelpList -> {
                    HelpCommandListBody(commands = overlay.commands, onRunCommand = onRunCommand)
                }
                is SlashCommandOverlayState.SkillList -> {
                    SkillCommandListBody(skills = overlay.skills, onRunCommand = onRunCommand)
                }
                is SlashCommandOverlayState.StructuredReply -> {
                    StructuredReplyBody(content = overlay.content)
                }
            }
        }
    }
}

@Composable
private fun OverlayHeader(
    title: String,
    monospaceTitle: Boolean,
    onCopy: (() -> Unit)?,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = overlayHeaderHorizontal, vertical = overlayHeaderVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontFamily = if (monospaceTitle) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onCopy != null) {
            OverlayIconButton(
                icon = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(R.string.chat_slash_result_copy),
                onClick = onCopy,
            )
        }
        OverlayIconButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_slash_result_close),
            onClick = onClose,
        )
    }
}

@Composable
private fun OverlayIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(overlayActionButtonSize)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(overlayIconSize),
        )
    }
}

@Composable
private fun HelpCommandListBody(
    commands: List<SlashCommand>,
    onRunCommand: (SlashCommand) -> Unit,
) {
    if (commands.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.chat_slash_empty),
            modifier = Modifier.fillMaxWidth().heightIn(min = overlayEmptyHeight).padding(Dimens.spacingL),
        )
        return
    }
    val groups = remember(commands) {
        listOf(
            SlashCommandSource.BUILTIN to R.string.chat_slash_source_builtin,
            SlashCommandSource.PLUGIN to R.string.chat_slash_source_plugin,
            SlashCommandSource.SKILL to R.string.chat_slash_source_skill,
        ).mapNotNull { (source, labelRes) ->
            val items = commands.filter { it.source == source }
            if (items.isEmpty()) null else labelRes to items
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = overlayMaxBodyHeight)
            .verticalScroll(rememberScrollState())
            .padding(vertical = Dimens.spacingS),
    ) {
        groups.forEach { (labelRes, items) ->
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(horizontal = overlayRowHorizontal, vertical = Dimens.spacingXs),
            )
            items.forEach { command ->
                CommandActionRow(command = command, onClick = { onRunCommand(command) })
            }
        }
    }
}

@Composable
private fun SkillCommandListBody(
    skills: List<SlashCommand>,
    onRunCommand: (SlashCommand) -> Unit,
) {
    if (skills.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = overlayEmptyHeight),
            contentAlignment = Alignment.Center,
        ) {
            EmptyStateHint(
                text = stringResource(R.string.chat_slash_empty),
                modifier = Modifier.fillMaxWidth().padding(Dimens.spacingL),
            )
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = overlayMaxBodyHeight)
            .verticalScroll(rememberScrollState())
            .padding(vertical = Dimens.spacingXs),
    ) {
        skills.forEach { skill ->
            CommandActionRow(command = skill, onClick = { onRunCommand(skill) })
        }
    }
}

@Composable
private fun CommandActionRow(
    command: SlashCommand,
    onClick: () -> Unit,
) {
    val usageSuffix = remember(command.name, command.usage) {
        command.usage.removePrefix("/${command.name}").trim()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = overlayRowHorizontal, vertical = overlayRowVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = "/${command.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (usageSuffix.isNotEmpty()) {
                    Text(
                        text = usageSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.textColors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (command.description.isNotBlank()) {
                Text(
                    text = command.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(overlayChevronSize),
        )
    }
}

@Composable
private fun StructuredReplyBody(content: String) {
    val blocks = remember(content) { parseSlashReplyBlocks(content) }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = overlayMaxBodyHeight)
                .verticalScroll(rememberScrollState())
                .padding(vertical = Dimens.spacingS),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is SlashReplyBlock.Heading -> {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.textColors.secondary,
                            modifier = Modifier.padding(horizontal = overlayKvHorizontal, vertical = Dimens.spacingXs),
                        )
                    }
                    is SlashReplyBlock.KeyValue -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = overlayKvHorizontal, vertical = overlayKvVertical),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = block.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.textColors.secondary,
                            )
                            Text(
                                text = block.value,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.textColors.primary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is SlashReplyBlock.Bullet -> {
                        Text(
                            text = "· ${block.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.textColors.primary,
                            modifier = Modifier.padding(horizontal = overlayKvHorizontal, vertical = Dimens.spacingXs),
                        )
                    }
                    is SlashReplyBlock.Paragraph -> {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.textColors.primary,
                            modifier = Modifier.padding(horizontal = overlayKvHorizontal, vertical = Dimens.spacingXs),
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 380)
@Composable
private fun SlashCommandOverlayPreview() {
    MioTheme {
        SlashCommandOverlayCard(
            overlay = SlashCommandOverlayState.StructuredReply(
                commandName = "status",
                content = "### 会话状态\n- 模型：GPT-5\n- 权限档位：GUARDED\n- 历史消息：12 条",
            ),
            permissions = null,
            onRunCommand = {},
            onCopy = {},
            onClose = {},
        )
    }
}
