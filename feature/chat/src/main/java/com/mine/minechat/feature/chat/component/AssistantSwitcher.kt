package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.chat.ChatDimens
import com.mine.minechat.feature.chat.R

// 助手切换下拉菜单：条目头像尺寸 / 内边距 / 间距（私有，仅本文件用）
private val drawerMenuAvatarSize = 32.dp
private val drawerMenuItemHorizontalPadding = 12.dp
private val drawerMenuItemVerticalPadding = 8.dp
private val drawerMenuItemGap = 12.dp

// 顶部助手切换器：当前助手（头像 + 名称 + 下拉箭头）→ 下拉菜单（与展示栏等宽居中，每条助手左侧头像 + 右侧名称）
@Composable
internal fun AssistantSwitcher(
    assistants: List<Assistant>,
    current: Assistant?,
    onSelect: (String) -> Unit,
) {
    var triggerWidth by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    // 锚点浮层收口：开合 + 拦截层 + 返回键归属统一走 AppPopover（二次点触发行 = 收）
    val popover = rememberAppPopoverState()

    AppPopover(state = popover) {
        AssistantSwitcherTrigger(
            current = current,
            onWidthChanged = { triggerWidth = it },
            onClick = popover::toggle,
        )
        DropdownMenu(
            expanded = popover.expanded,
            onDismissRequest = popover::dismiss,
            modifier = Modifier.width(with(density) { triggerWidth.toDp() }),
            shape = MaterialTheme.shapes.large,
            // 无焦点窗口：不抢焦点、不收键盘；外点/返回键归 AppPopover 的拦截层
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        ) {
            assistants.forEach { a ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelect(a.id)
                            popover.dismiss()
                        }
                        .padding(
                            horizontal = drawerMenuItemHorizontalPadding,
                            vertical = drawerMenuItemVerticalPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EntityIcon(
                        name = a.name.trim().take(1).ifEmpty { "A" },
                        image = a.avatar.takeIf { it.isNotBlank() },
                        style = entityAvatarStyle(drawerMenuAvatarSize),
                    )
                    Spacer(modifier = Modifier.width(drawerMenuItemGap))
                    Text(
                        text = a.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// 触发器行：头像 + 名称/提示双行 + 下拉箭头；无涟漪点击展开菜单，宽度经 onWidthChanged 上报（下拉菜单等宽用）
@Composable
private fun AssistantSwitcherTrigger(
    current: Assistant?,
    onWidthChanged: (Int) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { onWidthChanged(it.width) }
            .noRippleClickable { onClick() }
            .padding(ChatDimens.drawerItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(
            name = current?.name?.trim()?.take(1)?.ifEmpty { "A" } ?: "A",
            image = current?.avatar?.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(ChatDimens.drawerAssistantAvatarSize),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Dimens.spacingM),
        ) {
            Text(
                text = current?.name ?: stringResource(R.string.drawer_switch_assistant),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.drawer_switch_assistant_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(90f),
        )
    }
}
