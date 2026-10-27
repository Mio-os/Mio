package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens

// 动作圆内图标尺寸（44dp 圆内 20dp 图标，四周 12dp 呼吸）
private val SegmentTabActionIconSize = 20.dp

// 转圈 ⇄ 图标交叉渐变时长（2026-10-27 用户拍板：加载结束图标渐显，不瞬切）。
// Crossfade 首次组合不补间 ⇒ 页面刚出现不会无故闪；只有 loading 翻转才动。
private const val SegmentTabActionCrossfadeMs = 200

/**
 * 底部药丸两侧的动作圆（2026-10-22）：与 [SegmentTabRow] 同高同色同投影，
 * 圆内只有图标（[contentDescription] 必填，图标钮没有文字可读）。
 * [loading] = 进行中 → 圆内换转圈；[enabled] = false 时降透明度但仍占位。
 * 转圈 ⇄ 图标交接走 [Crossfade] 交叉渐变（2026-10-27）：拉取结束图标渐显，不瞬切。
 * [badgeCount] > 0 时图标右上角叠 M3 数字角标（独立元素，不混进图标；获取圆 = 远端获取数）。
 *
 * 两次法则上提：提供商详情（测连接/保存/获取/添加）与记忆页（历史/沉淀）共用。
 */
@Composable
fun SegmentTabAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    badgeCount: Int = 0,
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
            Crossfade(
                targetState = loading,
                animationSpec = tween(SegmentTabActionCrossfadeMs),
                label = "SegmentTabActionLoading",
            ) { spinning ->
                if (spinning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(SegmentTabActionIconSize),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    BadgedBox(
                        badge = {
                            if (badgeCount > 0) {
                                Badge { Text(badgeCount.toString()) }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = contentDescription,
                            modifier = Modifier.size(SegmentTabActionIconSize),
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
    }
}
