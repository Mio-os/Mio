package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 值胶囊：设置类行尾「当前值」的唯一件——固定高 32dp、宽随内容、左右 12dp 内衬的全圆角小气泡。
 *
 * §1 两次法则上提：偏好·外观页（字体家族/字号/字重三行）与助手·模型配置页（温度/Top-p/思考/压缩两行）
 * 曾各有一份同尺寸私有副本；全局配置页是第三个消费方，故合并成公共件，feature 内不再留副本。
 * 只承载一行短文本（超长由调用方决定传什么，本件 `maxLines = 1` 不换行）。
 */
@Composable
fun ValuePill(text: String, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Dimens.valuePillHeight)
            .clip(RoundedCornerShape(percent = 50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = Dimens.valuePillPaddingH),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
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
