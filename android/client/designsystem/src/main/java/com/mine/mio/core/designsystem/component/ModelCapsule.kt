package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.styleColors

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
    val pillShape = MaterialTheme.mioShapes.pill
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), pillShape)
            .clip(pillShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        ) {
            if (modelName.isNullOrBlank()) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.SettingsModel),
                    contentDescription = null,
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
