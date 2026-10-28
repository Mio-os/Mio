package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.ChatDimens
import com.mine.minechat.feature.chat.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// 长按菜单圆角（仅本文件使用）
private val DrawerMenuCorner = 16.dp
// 会话行高亮气泡：纵向内边距 6 / 高亮背景抬升 8dp
private val DrawerRowVerticalPadding = 6.dp
private val DrawerHighlightElevation = 8.dp
// 分区头左缩进：8（外边距）+ 12（内缩）= 20dp，与行内文字左对齐
private val DrawerHeaderTextInset = 20.dp

/**
 * 抽屉单条会话行（2026-09-25 自 SessionDrawerList.kt 拆出，避破 300 行硬限）：圆角高亮 + 点击进入 /
 * 长按弹菜单（右对齐）+ 多选勾选标识。
 *
 * [menuOffsetX] 由**列表级**一次测宽算出（原先每行一个 `BoxWithConstraints` 各自测宽，
 * 冷启动 N 行 = N 次子组合 + N 次约束传播）；数值与原先逐像素相同（列表宽 == 行宽，见 SessionDrawerList KDoc）。
 * 2026-09-26 ④ B批拆包：行内容（多选勾选 + 标题）拆 [DrawerSessionRowContent]（有效 66 → ~52）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DrawerSessionRow(
    session: ChatSession,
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
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val highlighted = if (multiSelectMode) inSelection else session.id == selectedSessionId
    val shape = RoundedCornerShape(ChatDimens.drawerSessionHighlightCorner)

    // 幽灵菜单守卫：Lazy item 被回收时 popup 随槽位一起销毁，且**不会回调** onDismissRequest ⇒
    // 状态残留（menuSessionId 仍指向该行）会让菜单在滚回视口时无故弹开。行 dispose 时补一次关闭。
    // rememberUpdatedState：只在**真正销毁**时判一次当前值，菜单正常关闭不触发多余回调。
    val menuOpenNow by rememberUpdatedState(menuOpen)
    DisposableEffect(Unit) { onDispose { if (menuOpenNow) onMenuDismiss() } }

    // [modifier] = 列表项动画槽（Lazy 侧传 Modifier.animateItem()）：必须落在**整行根节点**上，
    // 挂到内层 Row 会让淡出只罩住文字条、菜单锚点那层却留在原位。
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingS)  // 气泡左右外边距 8dp（气泡外；行间距由外层 spacedBy 统一）
                .clip(shape)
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
            DrawerSessionRowContent(session = session, multiSelectMode = multiSelectMode, inSelection = inSelection)
        }
        // ⚠ 这个 0 尺寸 wrapper Box **不可删**：DropdownMenu 的 popup 锚点 = 其宿主布局节点，
        // 竖直位置取锚点 bounds.bottom ⇒ 若让整行（Row/外层 Box）当锚点，菜单会**下移一整行**（视觉回归）。
        // 保留它 = 锚点仍是「行左上角那个 0 尺寸节点」，菜单照旧从行顶展开，与改动前逐像素一致。
        Box {
            SessionMenu(
                expanded = menuOpen,
                pinned = session.pinned,
                offsetX = menuOffsetX,
                onDismiss = onMenuDismiss,
                onMultiSelect = onMultiSelect,
                onTogglePin = onTogglePin,
                onRename = onRename,
                onDelete = onDelete,
            )
        }
    }
}

/** 行内容（2026-09-26 ④ B批拆包自 [DrawerSessionRow]）：多选勾选（非多选态不占位）+ 标题（空白回退「新聊天」）。 */
@Composable
private fun DrawerSessionRowContent(session: ChatSession, multiSelectMode: Boolean, inSelection: Boolean) {
    if (multiSelectMode) {
        Icon(
            imageVector = AppIcons.Settings_Check,
            contentDescription = null,
            tint = if (inSelection) MaterialTheme.colorScheme.primary else Color.Transparent,
            modifier = Modifier.size(Dimens.iconMedium),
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

/** 置顶分区头：透明字色，与日期头共用样式（[modifier] = 列表项动画槽，同 [DrawerSessionRow]）。 */
@Composable
internal fun PinnedSectionHeader(modifier: Modifier = Modifier) {
    SectionHeader(label = stringResource(R.string.drawer_pin), modifier = modifier)
}

/** 日期分区头：今天 / 昨天 / 同年「月日」/ 跨年「年月日」（[modifier] = 列表项动画槽）。 */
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

/** 分区头：透明无底条、仅 primary 字色 titleSmall（对齐 MR 日期头：其 surfaceContainerLow 背景被抽屉同色抵消，视觉即透明）。 */
@Composable
private fun SectionHeader(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(
            start = DrawerHeaderTextInset,
            top = Dimens.spacingS,
            bottom = Dimens.spacingS,
        ),
    )
}

/** 同年「M月d日」/ 跨年「yyyy年M月d日」。 */
private fun formatMonthDay(date: LocalDate, includeYear: Boolean): String {
    val pattern = if (includeYear) "yyyy年M月d日" else "M月d日"
    return DateTimeFormatter.ofPattern(pattern).format(date)
}

/** 长按会话标题弹出的圆角选项菜单：多选 / 置顶（取消置顶）/ 重命名 / 删除（右对齐 + 圆角）。 */
@Composable
private fun SessionMenu(
    expanded: Boolean,
    pinned: Boolean,
    offsetX: Dp,
    onDismiss: () -> Unit,
    onMultiSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(ChatDimens.drawerMenuWidth),
        offset = DpOffset(offsetX, 0.dp),
        shape = RoundedCornerShape(DrawerMenuCorner),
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
            text = { Text(stringResource(R.string.drawer_delete)) },
            onClick = onDelete,
        )
    }
}