package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors

// 列表分区组头（B 类纯业务模板）：主色小标题。
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.textColors.link,
        modifier = modifier.padding(top = MaterialTheme.mioSpacing.s),
    )
}

@Preview(showBackground = true)
@Composable
private fun SectionLabelPreview() {
    MioTheme {
        SectionLabel(text = "已挂载")
    }
}
