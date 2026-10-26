package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 宽胶囊：单行文本（null 显示 [noneText] 占位、次色）——背景图 / Tavern 绑定气泡共用样式。
 *
 * 2026-09-26 ④ B批拆包自 `AssistantSettingsScreen.kt` 整件平移；**2026-10-26 上提 designsystem**
 * （§5 两次法则：助手绑定页 + 聊天配置弹窗「注入」页两处消费 ⇒ 公共件，公共件内不再有 feature 副本）。
 */
@Composable
fun WideCapsule(
    text: String?,
    noneText: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text = text ?: noneText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WideCapsulePreview() {
    MineChatTheme {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            WideCapsule(text = "bg_av_1725358800.png", noneText = "未选择")
            WideCapsule(text = null, noneText = "未选择")
        }
    }
}
