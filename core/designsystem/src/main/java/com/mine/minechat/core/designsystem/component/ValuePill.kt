package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

// 值胶囊：设置类行尾「当前值」的唯一件——固定高 32dp、宽随内容、全圆角小气泡；
// 只承载一行短文本（不换行）
@Composable
fun ValuePill(text: String, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Dimens.valuePillHeight)
            .clip(RoundedCornerShape(percent = 50))
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), RoundedCornerShape(percent = 50))
            .padding(horizontal = Dimens.valuePillPaddingH),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ValuePillPreview() {
    MineChatTheme {
        Box(modifier = Modifier.padding(Dimens.spacingL)) {
            ValuePill(text = "跟随系统")
        }
    }
}
