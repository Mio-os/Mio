package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

// 宽胶囊（B 类纯业务模板）：外壳委托 A 类 `MioInsetCapsule`，可选前缀图标 + 单行文本。
@Composable
fun WideCapsule(
    text: String?,
    noneText: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
) {
    MioInsetCapsule(modifier = modifier) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaterialTheme.mioIcons.md),
            )
        }
        ScrollableSingleLineText(
            text = text ?: noneText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (text == null) MaterialTheme.textColors.secondary else MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Shared description and value layout for model, preset and tool configuration. */
@Composable
fun ConfigurationValue(description: String, capsule: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        Text(description, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        capsule()
    }
}

@Preview(showBackground = true)
@Composable
private fun WideCapsulePreview() {
    MioTheme {
        val spacing = MaterialTheme.mioSpacing
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.m),
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.l),
        ) {
            WideCapsule(text = "bg_av_1725358800.png", noneText = "未选择")
            WideCapsule(text = null, noneText = "未选择")
        }
    }
}
