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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val panelCorner = 20.dp
private val panelBottomGap = 6.dp
private val panelMaxBodyHeight = 280.dp
private val headerHorizontal = 14.dp
private val headerVertical = 10.dp
private val actionButtonSize = 28.dp
private val headerIconSize = 16.dp
private val rowHorizontal = 14.dp
private val rowVertical = 9.dp
private val rowChevronSize = 16.dp
private val kvHorizontal = 14.dp
private val kvVertical = 7.dp
private val emptyMinHeight = 96.dp
private const val shortReplyMaxChars = 64

// 聊天页斜杠命令宿主状态：草稿以 `/` 开头时按需拉取全量命令（内置/插件/技能），点击条目后显式触发执行。
internal data class SlashCommandHostState(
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
    onOpenPermissionMenu: (() -> Unit)? = null,
    onClearDraft: () -> Unit,
    onSendExpanded: (String) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
    onReloadSession: () -> Unit,
): SlashCommandHostState {
    val scope = rememberCoroutineScope()
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    var commands by remember(activeNodeId) { mutableStateOf<List<SlashCommand>>(emptyList()) }
    var overlay by remember(activeNodeId) { mutableStateOf<SlashCommandOverlayState?>(null) }
    val slashActive = draft.startsWith('/') && !draft.contains('\n')

    LaunchedEffect(activeNodeId, registry, slashActive) {
        if (slashActive) overlay = null
        if (registry == null || !slashActive) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { runSuspendCatching { registry.listAll() }.getOrDefault(emptyList()) }
        if (selection?.activeNodeId?.value.orEmpty() == activeNodeId) {
            commands = loaded
        }
    }

    val latestRegistry by androidx.compose.runtime.rememberUpdatedState(registry)
    val latestSessionId by androidx.compose.runtime.rememberUpdatedState(sessionId)
    val latestAssistantId by androidx.compose.runtime.rememberUpdatedState(assistantId)
    val latestModelId by androidx.compose.runtime.rememberUpdatedState(modelId)
    val latestCommands by androidx.compose.runtime.rememberUpdatedState(commands)
    val latestOpenPermissionMenu by androidx.compose.runtime.rememberUpdatedState(onOpenPermissionMenu)
    val latestClearDraft by androidx.compose.runtime.rememberUpdatedState(onClearDraft)
    val latestSendExpanded by androidx.compose.runtime.rememberUpdatedState(onSendExpanded)
    val latestNotice by androidx.compose.runtime.rememberUpdatedState(onNotice)
    val latestError by androidx.compose.runtime.rememberUpdatedState(onError)
    val latestReloadSession by androidx.compose.runtime.rememberUpdatedState(onReloadSession)

    val onTrigger: (SlashCommand, String) -> Unit = remember(activeNodeId, scope, selection) {
        { command, args ->
            val nodeAtTrigger = activeNodeId
            latestClearDraft()
            val trimmedArgs = args.trim()
            val openPerm = latestOpenPermissionMenu
            when {
                // 无参 `/mode` 等效于点开右上角配置盒的权限三选一菜单（无遮罩、自动避让键盘）。
                command.name == "mode" && trimmedArgs.isEmpty() && openPerm != null -> {
                    overlay = null
                    openPerm()
                }
                command.name == "help" && trimmedArgs.isEmpty() -> {
                    scope.launch {
                        val all = withContext(Dispatchers.IO) {
                            runSuspendCatching { latestRegistry?.listAll() }.getOrNull() ?: latestCommands
                        }
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrigger) {
                            overlay = SlashCommandOverlayState.HelpList(all)
                        }
                    }
                }
                command.name == "skills" && trimmedArgs.isEmpty() -> {
                    scope.launch {
                        val all = withContext(Dispatchers.IO) {
                            runSuspendCatching { latestRegistry?.listAll() }.getOrNull() ?: latestCommands
                        }
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrigger) {
                            overlay = SlashCommandOverlayState.SkillList(all.filter { it.source == SlashCommandSource.SKILL })
                        }
                    }
                }
                else -> {
                    overlay = null
                    scope.launch {
                        val rawInput = if (trimmedArgs.isBlank()) "/${command.name}" else "/${command.name} $trimmedArgs"
                        val ctx = SlashCommandContext(
                            sessionId = latestSessionId.orEmpty(),
                            assistantId = latestAssistantId,
                            modelId = latestModelId,
                            args = trimmedArgs,
                            rawInput = rawInput,
                        )
                        val result = try {
                            withContext(Dispatchers.IO) { command.execute(ctx) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrigger) {
                                latestError(t.message ?: "命令 /${command.name} 执行失败")
                            }
                            return@launch
                        }
                        if (selection?.activeNodeId?.value.orEmpty() != nodeAtTrigger) return@launch
                        when (result) {
                            is SlashCommandResult.Reply -> {
                                if (command.name == "compact") latestReloadSession()
                                val clean = result.text.trim()
                                if (!clean.contains('\n') && clean.length <= shortReplyMaxChars) {
                                    latestNotice(clean)
                                } else {
                                    overlay = SlashCommandOverlayState.StructuredReply(command.name, clean)
                                }
                            }
                            is SlashCommandResult.ExpandPrompt -> {
                                val merged = (result.promptAdditions + result.inputText)
                                    .filter { it.isNotBlank() }
                                    .joinToString("\n\n")
                                if (merged.isNotBlank()) latestSendExpanded(merged)
                            }
                            SlashCommandResult.Pass -> Unit
                        }
                    }
                }
            }
        }
    }
    val onDismissOverlay: () -> Unit = remember(activeNodeId) { { overlay = null } }

    return remember(commands, overlay, onTrigger, onDismissOverlay) {
        SlashCommandHostState(
            commands = commands,
            overlay = overlay,
            onTrigger = onTrigger,
            onDismissOverlay = onDismissOverlay,
        )
    }
}

// 输入框上方无遮罩毛玻璃面板（与 SlashCommandPopup 同槽同外观），承载 `/help`、`/skills`、`/status` 等回执。
@Composable
internal fun SlashCommandOverlayPanel(
    overlay: SlashCommandOverlayState?,
    hazeState: HazeState?,
    onRunCommand: (SlashCommand) -> Unit = {},
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (overlay == null) return
    val clipboard = LocalClipboardManager.current
    val copiedHint = stringResource(R.string.chat_slash_result_copied)
    BackHandler(enabled = com.mine.mio.core.designsystem.component.LocalNavForeground.current, onBack = onDismiss)

    SlashCommandOverlayCard(
        overlay = overlay,
        hazeState = hazeState,
        onRunCommand = onRunCommand,
        onCopy = { text ->
            clipboard.setText(AnnotatedString(text))
            onCopied(copiedHint)
        },
        onClose = onDismiss,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ComposerDimens.barMargin)
            .padding(bottom = panelBottomGap),
    )
}

@Composable
private fun SlashCommandOverlayCard(
    overlay: SlashCommandOverlayState,
    hazeState: HazeState?,
    onRunCommand: (SlashCommand) -> Unit,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    val panelShape = LocalMioStyleKit.current.shapes.shapeFor(panelCorner)
    val title = when (overlay) {
        is SlashCommandOverlayState.HelpList -> stringResource(R.string.chat_slash_commands_title)
        is SlashCommandOverlayState.SkillList -> stringResource(R.string.chat_slash_skills_title)
        is SlashCommandOverlayState.StructuredReply -> "/${overlay.commandName}"
    }
    val copyPayload = (overlay as? SlashCommandOverlayState.StructuredReply)?.content

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(surfaceStyle, panelShape, hazeState)
            .clip(panelShape),
    ) {
        OverlayHeader(
            title = title,
            monospaceTitle = overlay is SlashCommandOverlayState.StructuredReply,
            onCopy = copyPayload?.let { text -> { onCopy(text) } },
            onClose = onClose,
        )
        MioDivider()
        when (overlay) {
            is SlashCommandOverlayState.HelpList -> HelpCommandListBody(overlay.commands, onRunCommand)
            is SlashCommandOverlayState.SkillList -> SkillCommandListBody(overlay.skills, onRunCommand)
            is SlashCommandOverlayState.StructuredReply -> StructuredReplyBody(overlay.content)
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
    val iconPack = LocalMioIconPack.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = headerHorizontal, vertical = headerVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = if (monospaceTitle) MaterialTheme.mioCodeFontFamily else null,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onCopy != null) {
            OverlayIconButton(
                icon = iconPack.resolve(MioIconKey.Copy),
                contentDescription = stringResource(R.string.chat_slash_result_copy),
                onClick = onCopy,
            )
        }
        OverlayIconButton(
            icon = iconPack.resolve(MioIconKey.Close),
            contentDescription = stringResource(R.string.chat_slash_result_close),
            onClick = onClose,
        )
    }
}

@Composable
private fun OverlayIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(actionButtonSize)
            .clip(MaterialTheme.mioShapes.pill)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(headerIconSize),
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
            modifier = Modifier.fillMaxWidth().heightIn(min = emptyMinHeight).padding(Dimens.spacingL),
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
            .heightIn(max = panelMaxBodyHeight)
            .verticalScroll(rememberScrollState())
            .padding(vertical = Dimens.spacingS),
    ) {
        groups.forEach { (labelRes, items) ->
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(horizontal = rowHorizontal, vertical = Dimens.spacingXs),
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
            modifier = Modifier.fillMaxWidth().heightIn(min = emptyMinHeight),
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
            .heightIn(max = panelMaxBodyHeight)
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
            .padding(horizontal = rowHorizontal, vertical = rowVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        val codeFont = MaterialTheme.mioCodeFontFamily
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = "/${command.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = codeFont,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (usageSuffix.isNotEmpty()) {
                    Text(
                        text = usageSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = codeFont,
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
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(rowChevronSize),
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
                .heightIn(max = panelMaxBodyHeight)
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
                            modifier = Modifier.padding(horizontal = kvHorizontal, vertical = Dimens.spacingXs),
                        )
                    }
                    is SlashReplyBlock.KeyValue -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = kvHorizontal, vertical = kvVertical),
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
                            modifier = Modifier.padding(horizontal = kvHorizontal, vertical = Dimens.spacingXs),
                        )
                    }
                    is SlashReplyBlock.Paragraph -> {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.textColors.primary,
                            modifier = Modifier.padding(horizontal = kvHorizontal, vertical = Dimens.spacingXs),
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
            hazeState = null,
            onRunCommand = {},
            onCopy = {},
            onClose = {},
        )
    }
}
