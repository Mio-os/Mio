package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 角色卡字段卡私有尺寸（16dp 卡内边距）
private val CardFieldPadding = 16.dp

// 角色卡字段卡：标题 + 输入框的卡片式字段（单行/多行同走 EditorTextField）。
@Composable
internal fun CardField(
    title: String,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    minLines: Int = 1,
    maxLines: Int = 5,
    singleLine: Boolean = false,
    placeholder: String? = null,
) {
    Card {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CardFieldPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
            }
            // 单行/多行同走公共件：label 小字口径与多行分支一致
            EditorTextField(
                label = label,
                value = value,
                onValueChange = onValueChange,
                minLines = if (singleLine) 1 else minLines,
                maxLines = maxLines,
                placeholder = placeholder,
                labelStyle = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CardFieldPreview() {
    MineChatTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            CardField(
                title = "角色名称",
                label = "name",
                value = "艾莉丝",
                onValueChange = {},
                singleLine = true,
            )
            CardField(
                title = "角色描述",
                label = "description",
                value = "一位来自北方的旅行骑士……",
                onValueChange = {},
                minLines = 3,
                maxLines = 6,
            )
        }
    }
}
