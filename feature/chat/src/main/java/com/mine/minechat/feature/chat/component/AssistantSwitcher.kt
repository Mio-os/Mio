package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.chat.ChatDimens
import com.mine.minechat.feature.chat.R

// 助手切换下拉菜单：条目头像尺寸 / 内边距 / 间距（私有，仅本文件用）
private val drawerMenuAvatarSize = 32.dp
private val drawerMenuItemHorizontalPadding = 12.dp
private val drawerMenuItemVerticalPadding = 8.dp
private val drawerMenuItemGap = 12.dp

/**
 * 顶部助手切换器：当前助手（头像 + 名称 + 下拉箭头）→ 下拉菜单（圆角、与展示栏等宽居中，每条助手左侧头像 + 右侧名称）。
 * ④ B批拆包：触发器行拆 [AssistantSwitcherTrigger]（测宽经回调回灌主件），
 * 主件只留展开态 + Box{触发器 + 下拉菜单}（有效 84 → ~51）。
 */
@Composable
internal fun AssistantSwitcher(
    assistants: List<Assistant>,
    current: Assistant?,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 记录展示栏（触发器行）宽度，下拉菜单等宽并居中铺开
    var triggerWidth by remember { mutableStateOf(0) }
    val density = LocalDensity.current

    Box {
        AssistantSwitcherTrigger(
            current = current,
            onWidthChanged = { triggerWidth = it },
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(with(density) { triggerWidth.toDp() }),
            shape = MaterialTheme.shapes.large,
        ) {
            assistants.forEach { a ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelect(a.id)
                            expanded = false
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

/**
 * 触发器行：头像 + 名称/提示双行 + 下拉箭头；
 * 无涟漪点击展开菜单，宽度经 [onWidthChanged] 上报（下拉菜单等宽用）。
 */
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
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
