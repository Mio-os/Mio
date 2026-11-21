package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.NavBarMode

// 动作圆内图标尺寸（44dp 圆内 20dp 图标，四周 12dp 呼吸）
private val SegmentTabActionIconSize = 20.dp

// 转圈 ⇄ 图标交叉渐变时长。
// Crossfade 首次组合不补间 ⇒ 页面刚出现不会无故闪；只有 loading 翻转才动。
private const val SegmentTabActionCrossfadeMs = 200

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
    val glassNav = LocalNavBarMode.current == NavBarMode.Glass
    val glassMod = if (glassNav) Modifier.liquidGlassNavBar(backdrop = LocalTabsGlassBackdrop.current) else Modifier
    // 可点击 M3 宿主走 containerColor 适配器（44dp < 48 最小触达，外层 surface 会撑到 48）
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(Dimens.segmentTabActionSize).then(glassMod),
        shape = CircleShape,
        color = if (glassNav) Color.Transparent else solidColor(SchemeColorSlot.SurfaceContainerHigh),
        shadowElevation = if (glassNav) 0.dp else Dimens.segmentTabElevation,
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
                    // 定尺寸盒 = 图标本体：角标经共享件 CornerCountBadge 外溢画，不参与测量不撑盒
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
                        CornerCountBadge(
                            count = badgeCount,
                            color = if (enabled) {
                                MaterialTheme.textColors.secondary
                            } else {
                                MaterialTheme.textColors.disabled
                            },
                        )
                    }
                }
            }
        }
    }
}
