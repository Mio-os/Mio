package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors

// 绑定气泡（B 类纯业务模板）：分区小标题 + 卡内标题行 + 可选副标题 + 绑定名宽胶囊。
@Composable
fun BindingBubble(
    title: String,
    boundName: String?,
    noneText: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    description: String? = null,
    leadingIcon: ImageVector? = null,
) {
    CardGroup(modifier = modifier, title = { Text(title) }) {
        bindingItem(
            title = { title },
            boundName = boundName,
            noneText = { noneText },
            onClick = onClick,
            onLongClick = onLongClick,
            description = description?.let { text -> { text } },
            leadingIcon = leadingIcon,
        )
    }
}

fun CardGroupScope.bindingItem(
    title: @Composable () -> String,
    boundName: String?,
    noneText: @Composable () -> String,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
    description: (@Composable () -> String)? = null,
    leadingIcon: ImageVector? = null,
    leadingIconKey: MioIconKey? = null,
) {
    item(
        onClick = onClick,
        onLongClick = onLongClick,
        headlineContent = { Text(title()) },
        supportingContent = {
            val resolvedIcon = leadingIcon ?: leadingIconKey?.let { LocalMioIconPack.current.resolve(it) }
            if (description != null) {
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                    Text(description(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
                    WideCapsule(text = boundName, noneText = noneText(), leadingIcon = resolvedIcon)
                }
            } else {
                WideCapsule(text = boundName, noneText = noneText(), leadingIcon = resolvedIcon)
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun BindingBubblePreview() {
    MioTheme {
        val spacing = MaterialTheme.mioSpacing
        Column(
            modifier = Modifier.padding(spacing.l),
            verticalArrangement = Arrangement.spacedBy(spacing.l),
        ) {
            BindingBubble(title = "预设", boundName = "角色扮演增强", noneText = "未绑定", onClick = {})
            BindingBubble(title = "显示正则", boundName = null, noneText = "未绑定", onClick = {})
        }
    }
}
