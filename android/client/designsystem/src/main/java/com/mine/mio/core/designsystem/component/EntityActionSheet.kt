package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 弹层单条动作：图标 + 文字；destructive = 危险动作（图标与文字染 error 红），否则图标 primary
class SheetAction(
    val icon: ImageVector,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

// 实体三点动作弹层唯一 A 类门面（派发至 StylePack.compositeRenderer.EntityActionSheet）。
@Composable
fun EntityActionSheet(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    avatarText: String? = null,
    avatarImage: String? = null,
    onAvatarClick: (() -> Unit)? = null,
) {
    LocalMioStyleKit.current.compositeRenderer.EntityActionSheet(
        title = title,
        actions = actions,
        onDismiss = onDismiss,
        avatarText = avatarText,
        avatarImage = avatarImage,
        onAvatarClick = onAvatarClick,
    )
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
