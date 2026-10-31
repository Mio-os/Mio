package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 行尾尖角尺寸（与 EntityCard 三点同档，12dp 图标在 16dp 盒内）
private val RowChevronSize = 16.dp

/**
 * 只读「标签 — 值」行：**创建即定型、之后不可改**的字段用它（提供商 API 格式 / 语音协议），
 * 与可编辑字段（[EditorTextField]）同一套页内节奏，不另造卡片。
 *
 * [onClick] 非空 = 可点：行尾补一个右向尖角，暗示「点进下一层选」；
 * 为空 = 纯展示（左灰标签 + 右值）。
 */
@Composable
fun ReadOnlyFieldRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onClick != null) {
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(RowChevronSize),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ReadOnlyFieldRowPreview() {
    MineChatTheme {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            ReadOnlyFieldRow(label = "协议", value = "OpenAI 兼容")
            ReadOnlyFieldRow(label = "音频格式", value = "MP3", onClick = {})
        }
    }
}
