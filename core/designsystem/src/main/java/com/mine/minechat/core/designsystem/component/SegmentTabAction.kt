package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors

// 动作圆内图标尺寸（44dp 圆内 20dp 图标，四周 12dp 呼吸）
private val SegmentTabActionIconSize = 20.dp

// 转圈 ⇄ 图标交叉渐变时长。
// Crossfade 首次组合不补间 ⇒ 页面刚出现不会无故闪；只有 loading 翻转才动。
private const val SegmentTabActionCrossfadeMs = 200

// 数字角标：去气泡、8sp、落点对准图标圆环缺口正中，多位数以中心对称外扩
private val SegmentTabActionBadgeFontSize = 8.sp
private val SegmentTabActionBadgeLineHeight = 8.sp
private val SegmentTabActionBadgeOffsetX = 6.5.dp
private val SegmentTabActionBadgeOffsetY = (-6.5).dp

// 底部药丸两侧的动作圆：与 SegmentTabRow 同高同色同投影，圆内只有图标（contentDescription 必填）；
// loading = 圆内换转圈（Crossfade 交接）；badgeCount > 0 时图标右上角叠无气泡裸数字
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
                    // 定尺寸盒 = 图标本体：角标 Text 以中心偏移溢出画，不参与测量不撑盒
                    Box(modifier = Modifier.size(SegmentTabActionIconSize)) {
                        Icon(
                            imageVector = icon,
                            contentDescription = contentDescription,
                            modifier = Modifier.size(SegmentTabActionIconSize),
                            tint = if (enabled) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.textColors.disabled
                            },
                        )
                        if (badgeCount > 0) {
                            Text(
                                text = badgeCount.toString(),
                                style = TextStyle(
                                    fontSize = SegmentTabActionBadgeFontSize,
                                    lineHeight = SegmentTabActionBadgeLineHeight,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = if (enabled) {
                                    MaterialTheme.textColors.secondary
                                } else {
                                    MaterialTheme.textColors.disabled
                                },
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .offset(
                                        x = SegmentTabActionBadgeOffsetX,
                                        y = SegmentTabActionBadgeOffsetY,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}
