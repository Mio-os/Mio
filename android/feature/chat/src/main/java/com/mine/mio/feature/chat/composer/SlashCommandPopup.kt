package com.mine.mio.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing

private val slashPanelCorner = 20.dp
private val slashPanelBottomGap = 6.dp
private val slashPanelMaxHeight = 256.dp
private val slashHeaderHorizontal = 14.dp
private val slashHeaderVertical = 10.dp
private val slashHeaderIconSize = 15.dp
private val slashRowHorizontal = 12.dp
private val slashRowVertical = 9.dp
private val slashRowGap = 10.dp
private val slashBadgeBoxSize = 32.dp
private val slashBadgeBoxCorner = 10.dp
private val slashBadgeIconSize = 16.dp
private val slashPillHorizontal = 7.dp
private val slashPillVertical = 2.dp
private val slashCountHorizontal = 6.dp
private val slashCountVertical = 1.dp
private const val slashEnterMillis = 120

// 草稿斜杠查询解析结果：仅当文本以 `/` 开头且为单行时激活命令匹配。
internal data class SlashDraftQuery(
    val token: String,
    val args: String,
    val hasArgsSeparator: Boolean,
)

internal fun parseSlashDraftQuery(draft: String): SlashDraftQuery? {
    if (!draft.startsWith('/') || draft.contains('\n')) return null
    val body = draft.removePrefix("/")
    val sep = body.indexOfFirst { it.isWhitespace() }
    return if (sep < 0) {
        SlashDraftQuery(token = body.lowercase(), args = "", hasArgsSeparator = false)
    } else {
        SlashDraftQuery(
            token = body.substring(0, sep).lowercase(),
            args = body.substring(sep + 1).trim(),
            hasArgsSeparator = true,
        )
    }
}

// 按查询词过滤可用命令：输入命令名阶段支持前缀/包含/简介匹配；已输参数阶段优先精确命中命令名，允许继续点击触发。
internal fun filterSlashCommands(commands: List<SlashCommand>, query: SlashDraftQuery): List<SlashCommand> {
    if (commands.isEmpty()) return emptyList()
    val token = query.token
    if (token.isEmpty()) return commands
    if (query.hasArgsSeparator) {
        return commands.filter { it.name.equals(token, ignoreCase = true) }
    }
    val prefix = commands.filter { it.name.startsWith(token, ignoreCase = true) }
    val contains = commands.filter {
        !it.name.startsWith(token, ignoreCase = true) &&
            (it.name.contains(token, ignoreCase = true) || it.description.contains(token, ignoreCase = true))
    }
    return prefix + contains
}

// 输入框上方悬浮斜杠命令面板：复用输入栏同族毛玻璃/质感表面，点击条目才显式触发对应命令事件。
@Composable
internal fun SlashCommandPopup(
    draft: String,
    commands: List<SlashCommand>,
    hazeState: HazeState?,
    onCommandClick: (SlashCommand, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = remember(draft) { parseSlashDraftQuery(draft) }
    val keyedMatched = remember(commands, query) {
        val raw = if (query == null) emptyList() else filterSlashCommands(commands, query)
        val seen = HashMap<String, Int>(raw.size)
        raw.map { cmd ->
            val base = "${cmd.source.name}:${cmd.name}"
            val count = (seen[base] ?: 0) + 1
            seen[base] = count
            (if (count == 1) base else "$base#$count") to cmd
        }
    }
    val visible = query != null && keyedMatched.isNotEmpty()
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    val panelShape = MaterialTheme.mioShapes.shapeFor(slashPanelCorner)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(mioTween(slashEnterMillis, easing = FastOutSlowInEasing)),
        exit = ExitTransition.None,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ComposerDimens.barMargin)
            .padding(bottom = slashPanelBottomGap),
    ) {
        if (keyedMatched.isEmpty()) return@AnimatedVisibility
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surface(surfaceStyle, panelShape, hazeState)
                .clip(panelShape),
        ) {
            SlashPopupHeader(count = keyedMatched.size)
            MioDivider()
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = slashPanelMaxHeight),
            ) {
                items(keyedMatched, key = { it.first }, contentType = { "command" }) { (_, command) ->
                    SlashCommandRow(
                        command = command,
                        activeArgs = query?.args.orEmpty(),
                        onClick = { onCommandClick(command, query?.args.orEmpty()) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SlashPopupHeader(count: Int) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val engine = LocalSurfaceEngine.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = slashHeaderHorizontal, vertical = slashHeaderVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Shell),
            contentDescription = null,
            tint = MaterialTheme.styleColors.colorScheme.primary,
            modifier = Modifier.size(slashHeaderIconSize),
        )
        Text(
            text = stringResource(R.string.chat_slash_commands_title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
        )
        Box(
            modifier = Modifier
                .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
                .padding(horizontal = slashCountHorizontal, vertical = slashCountVertical),
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = engine.badgeContentColor(),
            )
        }
        Box(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.chat_slash_click_to_run),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

@Composable
private fun SlashCommandRow(
    command: SlashCommand,
    activeArgs: String,
    onClick: () -> Unit,
) {
    val badge = commandBadgeStyle(command.source)
    val engine = LocalSurfaceEngine.current
    val badgeShape = MaterialTheme.mioShapes.shapeFor(slashBadgeBoxCorner)
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val codeFont = MaterialTheme.mioCodeFontFamily
    val usageSuffix = remember(command.name, command.usage) {
        command.usage.removePrefix("/${command.name}").trim()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = slashRowHorizontal, vertical = slashRowVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(slashRowGap),
    ) {
        Box(
            modifier = Modifier
                .size(slashBadgeBoxSize)
                .surface(engine.surface(SurfaceSlot.DialogInset, null), badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = badge.icon,
                contentDescription = null,
                tint = badge.iconTint,
                modifier = Modifier.size(slashBadgeIconSize),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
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
                val argPreview = activeArgs.ifBlank { usageSuffix }
                if (argPreview.isNotBlank()) {
                    Text(
                        text = argPreview,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = codeFont,
                        color = if (activeArgs.isNotBlank()) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.textColors.secondary,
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
                .padding(horizontal = slashPillHorizontal, vertical = slashPillVertical),
        ) {
            Text(
                text = stringResource(badge.labelRes),
                style = MaterialTheme.typography.labelSmall,
                color = engine.badgeContentColor(),
            )
        }
    }
}

private data class SlashBadgeStyle(
    val icon: ImageVector,
    val iconTint: Color,
    val labelRes: Int,
)

@Composable
private fun commandBadgeStyle(source: SlashCommandSource): SlashBadgeStyle {
    val iconPack = LocalMioIconPack.current
    return when (source) {
        SlashCommandSource.BUILTIN -> SlashBadgeStyle(
            icon = iconPack.resolve(MioIconKey.Shell),
            iconTint = MaterialTheme.styleColors.colorScheme.primary,
            labelRes = R.string.chat_slash_source_builtin,
        )
        SlashCommandSource.PLUGIN -> SlashBadgeStyle(
            icon = iconPack.resolve(MioIconKey.Tools),
            iconTint = MaterialTheme.styleColors.colorScheme.secondary,
            labelRes = R.string.chat_slash_source_plugin,
        )
        SlashCommandSource.SKILL -> SlashBadgeStyle(
            icon = iconPack.resolve(MioIconKey.SettingsSkill),
            iconTint = MaterialTheme.styleColors.colorScheme.tertiary,
            labelRes = R.string.chat_slash_source_skill,
        )
    }
}

@Preview(showBackground = true, widthDp = 380)
@Composable
private fun SlashCommandPopupPreview() {
    MioTheme {
        SlashCommandPopup(
            draft = "/",
            commands = listOf(
                SlashCommand("help", "列出当前可用的全部斜杠命令", "/help", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
                SlashCommand("compact", "触发一次当前会话上下文压缩", "/compact", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
                SlashCommand("mode", "查看或切换权限档位", "/mode <plan|guarded|full>", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
                SlashCommand("code-review", "执行代码审查技能", "/code-review [说明]", SlashCommandSource.SKILL, execute = { SlashCommandResult.Pass }),
            ),
            hazeState = null,
            onCommandClick = { _, _ -> },
        )
    }
}
