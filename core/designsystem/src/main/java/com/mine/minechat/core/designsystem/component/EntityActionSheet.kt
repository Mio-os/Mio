package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 实体动作弹层私有尺寸：头部头像（对齐 MR 弹层头 40dp，见 design/claude/ui-rules.md §3.7）
private val SheetAvatarSize = 40.dp

/**
 * 弹层单条动作：图标 + 文字。[destructive] = 危险动作（图标与文字同染 error 红），
 * 否则图标 primary / 文字默认色——全部五处调用点均为此二元配色，无第三种。
 */
class SheetAction(
    val icon: ImageVector,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 实体三点动作弹层（全项目唯一标准）：头部（可选首字头像）+ 分割线 + 动作行列表。
 * 动作行**不自动关闭弹层**——收不收由调用方 onClick 自行决定（预设「导出」需保持
 * 弹层到文件选择器回调后再统一收起）。
 * 两次法则：提供商/预设/正则组/世界书/助手五份同构私有副本 → 上提归一。
 * [avatarText] 非空 = 头像头（助手/世界书），null = 纯文字头（提供商/预设/正则组）；
 * [avatarImage] 为可选图片引用（绝对路径 / URL），空则回落首字圆。
 */
@Composable
fun EntityActionSheet(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    avatarText: String? = null,
    avatarImage: String? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingXl),
        ) {
            SheetHeader(title = title, avatarText = avatarText, avatarImage = avatarImage)
            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
            actions.forEach { action ->
                ListItem(
                    leadingContent = {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            tint = if (action.destructive) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    },
                    modifier = Modifier.clickable(onClick = action.onClick),
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) {
                    Text(
                        text = action.label,
                        color = if (action.destructive) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            }
        }
    }
}

/** 弹层头部：[avatarText] null = 单行标题；非空 = 40dp 首字头像 + 标题（间距 spacingM）。 */
@Composable
private fun SheetHeader(title: String, avatarText: String?, avatarImage: String?) {
    if (avatarText == null) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        )
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(
            name = avatarText,
            image = avatarImage,
            style = entityAvatarStyle(SheetAvatarSize),
        )
        Text(text = title, style = MaterialTheme.typography.titleMedium)
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityActionSheetPreview() {
    MineChatTheme {
        EntityActionSheet(
            title = "角色扮演增强",
            avatarText = "角",
            actions = listOf(
                SheetAction(icon = AppIcons.Chat_CopyOutline, label = "复制", onClick = {}),
                SheetAction(icon = AppIcons.Settings_Delete, label = "删除", destructive = true, onClick = {}),
            ),
            onDismiss = {},
        )
    }
}
