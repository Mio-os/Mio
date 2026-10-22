package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens

// 动作圆内图标尺寸（44dp 圆内 20dp 图标，四周 12dp 呼吸）
private val ProviderTabActionIconSize = 20.dp

/**
 * 提供商详情·底部药丸两侧的动作圆（2026-10-22）：与 `SegmentTabRow` 同高同色同投影，
 * 圆内只有图标（[contentDescription] 必填，图标钮没有文字可读）。
 * [loading] = 进行中（测试连接 / 拉取目录）→ 圆内换转圈；[enabled] = false 时降透明度但仍占位。
 */
@Composable
internal fun ProviderTabAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(Dimens.segmentTabActionSize),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = Dimens.segmentTabElevation,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(ProviderTabActionIconSize),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(ProviderTabActionIconSize),
                    tint = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    },
                )
            }
        }
    }
}
