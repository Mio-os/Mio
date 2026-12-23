package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

// 模型宽胶囊私有尺寸：品牌 logo / 占位图标 20dp
private val ModelCapsuleIconSize = 20.dp

// 模型宽胶囊：品牌 logo + 模型名（空 → 占位图标 + 次色文案）；
// CircleShape 全圆 + surfaceContainerHigh，点击由外层行承载
@Composable
fun ModelCapsule(
    modelName: String?,
    noneText: String,
    modifier: Modifier = Modifier,
    brandName: String? = modelName,
) {
    // 填充归 CPU 插槽 SurfaceSlot.ControlInset 收口（纯新拟态呈内凹槽、经典保持 surfaceContainerHigh）
    Surface(
        modifier = modifier.fillMaxWidth().surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        ) {
            if (modelName.isNullOrBlank()) {
                Icon(
                    imageVector = AppIcons.Settings_Model,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ModelCapsuleIconSize),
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
                        size = ModelCapsuleIconSize,
                        contentSize = ModelCapsuleIconSize,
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
}

@Preview(showBackground = true)
@Composable
private fun ModelCapsulePreview() {
    MioTheme {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            ModelCapsule(modelName = "claude-sonnet-5", noneText = "未选择")
            ModelCapsule(modelName = null, noneText = "未选择")
        }
    }
}
