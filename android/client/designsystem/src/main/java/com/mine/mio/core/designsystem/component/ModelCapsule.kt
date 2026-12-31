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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

// 模型宽胶囊（B 类纯业务模板）：外壳委托 A 类 `MioInsetCapsule`，仅组合品牌图标与模型名称语义。
@Composable
fun ModelCapsule(
    modelName: String?,
    noneText: String,
    modifier: Modifier = Modifier,
    brandName: String? = modelName,
) {
    val iconSize = MaterialTheme.mioIcons.md
    MioInsetCapsule(modifier = modifier) {
        if (modelName.isNullOrBlank()) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.SettingsModel),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize),
            )
            Text(
                text = noneText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
            )
        } else {
            EntityIcon(
                name = brandName ?: modelName,
                type = BrandIconType.Model,
                style = EntityIconStyle(
                    size = iconSize,
                    contentSize = iconSize,
                ),
            )
            Text(
                text = modelName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ModelCapsulePreview() {
    MioTheme {
        val spacing = MaterialTheme.mioSpacing
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.m),
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.l),
        ) {
            ModelCapsule(modelName = "claude-sonnet-5", noneText = "未选择")
            ModelCapsule(modelName = null, noneText = "未选择")
        }
    }
}
