package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 列表分区组头（主色小标题）：预设条目页「已挂载 / 未挂载」、世界书详情「条目」共用。
 * 自 PresetEntriesTab 私有按 §5 两次法则上提（2026-09-18，第二消费方 = 世界书详情页）。
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = Dimens.spacingS),
    )
}

@Preview(showBackground = true)
@Composable
private fun SectionLabelPreview() {
    MineChatTheme {
        SectionLabel(text = "已挂载")
    }
}
