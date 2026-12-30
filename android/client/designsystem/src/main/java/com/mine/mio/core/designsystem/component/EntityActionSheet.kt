package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.styleColors

// 实体动作弹层私有尺寸：头部头像（弹层头 40dp，见 design/claude/ui-rules.md §3.7）
private val SheetAvatarSize = 40.dp

// 弹层单条动作：图标 + 文字；destructive = 危险动作（图标与文字染 error 红），否则图标 primary
class SheetAction(
    val icon: ImageVector,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

// 实体三点动作弹层（全项目唯一标准）：头部（可选首字头像/图片）+ 分割线 + 动作行列表；
// 动作行不自动关闭弹层，收不收由调用方 onClick 决定
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntityActionSheet(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    avatarText: String? = null,
    avatarImage: String? = null,
    onAvatarClick: (() -> Unit)? = null,
) {
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingXl),
        ) {
            SheetHeader(
                title = title,
                avatarText = avatarText,
                avatarImage = avatarImage,
                onAvatarClick = onAvatarClick,
            )
            MioDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
            actions.forEach { action ->
                LocalMioStyleKit.current.controlRenderer.ListItem(
                    headlineContent = {
                        Text(
                            text = action.label,
                            color = if (action.destructive) MaterialTheme.textColors.danger else Color.Unspecified,
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            tint = if (action.destructive) {
                                MaterialTheme.styleColors.colorScheme.error
                            } else {
                                MaterialTheme.styleColors.colorScheme.primary
                            },
                        )
                    },
                    modifier = Modifier.clickable(onClick = action.onClick),
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

// 弹层头部：avatarText null = 单行标题；非空 = 40dp 首字头像/图片 + 标题（支持点击换头像）
@Composable
private fun SheetHeader(
    title: String,
    avatarText: String?,
    avatarImage: String?,
    onAvatarClick: (() -> Unit)? = null,
) {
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
        val avatarModifier = if (onAvatarClick != null) {
            Modifier.clip(LocalMioStyleKit.current.tokens.shapes.avatar).clickable(onClick = onAvatarClick)
        } else {
            Modifier
        }
        EntityIcon(
            name = avatarText,
            image = avatarImage,
            style = entityAvatarStyle(SheetAvatarSize),
            modifier = avatarModifier,
        )
        Text(text = title, style = MaterialTheme.typography.titleMedium)
    }
}

@Preview(showBackground = true)
@Composable
private fun EntityActionSheetPreview() {
    MioTheme {
        val iconPack = LocalMioIconPack.current
        EntityActionSheet(
            title = "角色扮演增强",
            avatarText = "角",
            actions = listOf(
                SheetAction(icon = iconPack.resolve(MioIconKey.Copy), label = "复制", onClick = {}),
                SheetAction(icon = iconPack.resolve(MioIconKey.Delete), label = "删除", destructive = true, onClick = {}),
            ),
            onDismiss = {},
        )
    }
}
