package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 角色卡字段卡私有尺寸（对齐 MR AssistantPromptPage：16dp 卡内边距）
private val CardFieldPadding = 16.dp

/**
 * 角色卡字段卡：标题 + 输入框（对齐 MR PromptField 的卡片式字段）。
 * 多行走 [CursorFollowTextField]（min~max 行生长 + 到顶框内滚 + 光标跟随），
 * 单行走老式 OutlinedTextField（无框内滚动需求）；两分支同 14dp 圆角。
 * 2026-09-26 ④ B批拆包：自 AssistantPromptScreen.kt 整件平移（两次法则：AssistantCardSubPages
 * 三张子页 10 处消费，本就是跨文件共享件），签名与函数体逐字不变。
 */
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
            if (singleLine) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                    shape = RoundedCornerShape(Dimens.cursorFieldCorner),
                    singleLine = true,
                    placeholder = placeholder?.let { { Text(it) } },
                )
            } else {
                CursorFollowTextField(
                    value = value,
                    onValueChange = onValueChange,
                    label = label,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = minLines,
                    maxLines = maxLines,
                    placeholder = placeholder,
                    labelStyle = MaterialTheme.typography.bodySmall,
                )
            }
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
