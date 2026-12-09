package com.mine.mio.feature.chat.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.chat.ChatDimens
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.SessionListItem
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// 长按菜单圆角（仅本文件使用）
private val DrawerMenuShape = RoundedCornerShape(16.dp)
private val DrawerRowShape = RoundedCornerShape(ChatDimens.drawerSessionHighlightCorner)
// 会话行高亮气泡：纵向内边距 6 / 高亮背景抬升 8dp
private val DrawerRowVerticalPadding = 6.dp
private val DrawerHighlightElevation = 8.dp
// 分区头左缩进：8（外边距）+ 12（内缩）= 20dp，与行内文字左对齐
private val DrawerHeaderTextInset = 20.dp
private val DrawerRoleBadgeSize = 20.dp
private val DrawerWorkspaceIconSize = 18.dp
private val DrawerWorkspaceActionSize = 32.dp

// 抽屉单条会话行：圆角高亮 + 点击进入 / 长按弹菜单（右对齐）+ 多选勾选标识；menuOffsetX 由列表级一次测宽算出
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DrawerSessionRow(
    session: ChatSession,
    mountedAssistant: Assistant? = null,
    selectedSessionId: String?,
    multiSelectMode: Boolean,
    inSelection: Boolean,
    menuOpen: Boolean,
    menuOffsetX: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenuDismiss: () -> Unit,
    onMultiSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onBranch: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val highlighted = if (multiSelectMode) inSelection else session.id == selectedSessionId

    // 幽灵菜单守卫：Lazy item 被回收时 popup 随槽位销毁且不回调 onDismissRequest，行 dispose 时补一次关闭
    val menuOpenNow by rememberUpdatedState(menuOpen)
    DisposableEffect(Unit) { onDispose { if (menuOpenNow) onMenuDismiss() } }

    // modifier = 列表项动画槽（Lazy 侧传 animateItem()）：必须落在整行根节点上
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingS)  // 气泡左右外边距 8dp（行间距由外层 spacedBy 统一）
                .clip(DrawerRowShape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .background(
                    if (highlighted) MaterialTheme.colorScheme.surfaceColorAtElevation(DrawerHighlightElevation) else Color.Transparent
                )
                .padding(
                    horizontal = Dimens.spacingM,
                    vertical = DrawerRowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerSessionRowContent(
                session = session,
                mountedAssistant = mountedAssistant,
                multiSelectMode = multiSelectMode,
                inSelection = inSelection,
            )
        }
        // 0 尺寸 wrapper 不可删：DropdownMenu 的 popup 锚点 = 其宿主节点，让整行当锚点菜单会下移一整行；
// 收口件 AppPopover 在同一节点上补拦截层 + 返回键归属（长按菜单无焦点窗口自身收不到返回键/外点）。
        AppPopover(expanded = menuOpen, onDismiss = onMenuDismiss) {
            SessionMenu(
                expanded = menuOpen,
                pinned = session.pinned,
                offsetX = menuOffsetX,
                onDismiss = onMenuDismiss,
                onMultiSelect = onMultiSelect,
                onTogglePin = onTogglePin,
                onRename = onRename,
                onBranch = onBranch,
                onDelete = onDelete,
            )
        }
    }
}

// 行内容：多选勾选（非多选态不占位）+ 已挂载角色卡小头像（可选）+ 标题（空白回退「新聊天」）
@Composable
private fun DrawerSessionRowContent(
    session: ChatSession,
    mountedAssistant: Assistant?,
    multiSelectMode: Boolean,
    inSelection: Boolean,
) {
    if (multiSelectMode) {
        Icon(
            imageVector = AppIcons.Settings_Check,
            contentDescription = null,
            tint = if (inSelection) MaterialTheme.colorScheme.primary else Color.Transparent,
            modifier = Modifier.size(Dimens.iconMedium),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingS))
    } else if (mountedAssistant != null) {
        EntityIcon(
            name = mountedAssistant.name.trim().take(1).ifBlank { "A" },
            image = mountedAssistant.avatar.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(DrawerRoleBadgeSize),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingS))
    }
    Text(
        text = session.title.ifBlank { stringResource(R.string.chat_new_chat_title) },
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// 工作区折叠分组头：目录/日常图标 + 名称 + 数量 + 快捷新建按钮 + 折叠箭头。
@Composable
internal fun DrawerWorkspaceHeaderRow(
    header: SessionListItem.WorkspaceHeader,
    onToggle: () -> Unit,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (header.collapsed) 0f else 90f,
        label = "drawer-workspace-chevron",
    )
    val label = if (header.isDaily) stringResource(R.string.drawer_workspace_daily) else header.title
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingS)
            .clip(DrawerRowShape)
            .clickable(onClick = onToggle)
            .padding(start = Dimens.spacingM, end = Dimens.spacingXs, top = Dimens.spacingXs, bottom = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.textColors.secondary,
            modifier = Modifier
                .size(DrawerWorkspaceIconSize)
                .rotate(rotation),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingXs))
        Icon(
            imageVector = if (header.isDaily) AppIcons.Chat_Text else AppIcons.Workenv_Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(DrawerWorkspaceIconSize),
        )
        Spacer(modifier = Modifier.width(Dimens.spacingS))
        Text(
            text = if (header.count > 0) "$label · ${header.count}" else label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onNewChat,
            modifier = Modifier.size(DrawerWorkspaceActionSize),
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.drawer_workspace_new_chat),
                tint = MaterialTheme.textColors.secondary,
                modifier = Modifier.size(DrawerWorkspaceIconSize),
            )
        }
    }
}

// 置顶分区头：透明字色，与日期头共用样式（modifier = 列表项动画槽）
@Composable
internal fun PinnedSectionHeader(modifier: Modifier = Modifier) {
    SectionHeader(label = stringResource(R.string.drawer_pin), modifier = modifier)
}

// 日期分区头：今天 / 昨天 / 同年「月日」/ 跨年「年月日」（modifier = 列表项动画槽）
@Composable
internal fun DateSectionHeader(date: LocalDate, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val label = when (date) {
        today -> stringResource(R.string.drawer_today)
        today.minusDays(1) -> stringResource(R.string.drawer_yesterday)
        else -> formatMonthDay(date, includeYear = date.year != today.year)
    }
    SectionHeader(label, modifier)
}

// 分区头：透明无底条、仅 primary 字色 titleSmall
@Composable
private fun SectionHeader(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.textColors.link,
        modifier = modifier.padding(
            start = DrawerHeaderTextInset,
            top = Dimens.spacingS,
            bottom = Dimens.spacingS,
        ),
    )
}

// 同年「M月d日」/ 跨年「yyyy年M月d日」
private fun formatMonthDay(date: LocalDate, includeYear: Boolean): String {
    val pattern = if (includeYear) "yyyy年M月d日" else "M月d日"
    return DateTimeFormatter.ofPattern(pattern).format(date)
}

// 长按会话标题弹出的圆角选项菜单：多选 / 置顶 / 重命名 / 创建分支 / 删除（右对齐 + 圆角）
@Composable
private fun SessionMenu(
    expanded: Boolean,
    pinned: Boolean,
    offsetX: Dp,
    onDismiss: () -> Unit,
    onMultiSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onBranch: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(ChatDimens.drawerMenuWidth),
        offset = DpOffset(offsetX, 0.dp),
        shape = DrawerMenuShape,
        // 无焦点（不动焦点链/不收键盘）；外点与返回键归宿主 AppPopover
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.drawer_multi_select)) },
            onClick = onMultiSelect,
        )
        DropdownMenuItem(
            text = { Text(if (pinned) stringResource(R.string.drawer_unpin) else stringResource(R.string.drawer_pin)) },
            onClick = onTogglePin,
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.drawer_rename)) },
            onClick = onRename,
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.drawer_branch)) },
            onClick = onBranch,
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.drawer_delete)) },
            onClick = onDelete,
        )
    }
}
