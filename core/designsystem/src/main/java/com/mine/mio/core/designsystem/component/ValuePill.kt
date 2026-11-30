package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

private val valuePillGap = 2.dp
private val valuePillChevronSize = 16.dp

// 值指示器：设置类行尾「当前值」的唯一件——无框主题色短文本 + 轻右箭头，
// 替代原有实心底框，保持紧凑不抢戏。
@Composable
fun ValuePill(text: String, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(valuePillGap),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.textColors.tertiary,
            modifier = Modifier.size(valuePillChevronSize),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ValuePillPreview() {
    MioTheme {
        Box(modifier = Modifier.padding(Dimens.spacingL)) {
            ValuePill(text = "跟随系统")
        }
    }
}
