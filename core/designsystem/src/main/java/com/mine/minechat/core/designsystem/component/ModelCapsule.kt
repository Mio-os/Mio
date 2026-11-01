package com.mine.minechat.core.designsystem.component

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/** 模型宽胶囊私有尺寸：品牌 logo / 占位图标 20dp（原助手页私有尺寸，随件平移）。 */
private val ModelCapsuleIconSize = 20.dp

/**
 * 模型宽胶囊：**品牌 logo + 模型名**（[modelName] 空 → 占位图标 + [noneText] 次色）；
 * CircleShape 全圆 + surfaceContainerHigh，点击由外层行承载。
 * 「标题 + 副标题 + 气泡」模型行样式的气泡件（助手模型设置页同款，用户令
 * 全局配置模型选择分区照写）。
 *
 * 上提 designsystem（§5 两次法则：助手「模型设置」+ 全局配置「模型选择」两处消费；
 * 原助手私有 `ChatModelCapsule` 平移退役，助手侧传 `noneText = 「未选择」` 逐字不变）。
 */
@Composable
fun ModelCapsule(
    modelName: String?,
    noneText: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                EntityIcon(
                    name = modelName,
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
    MineChatTheme {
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
