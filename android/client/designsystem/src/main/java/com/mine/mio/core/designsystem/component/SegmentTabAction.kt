package com.mine.mio.core.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors

// 动作圆内图标尺寸（44dp 圆内 20dp 图标，四周 12dp 呼吸）
private val SegmentTabActionIconSize = 20.dp

// 转圈 ⇄ 图标交叉渐变时长。
// Crossfade 首次组合不补间 ⇒ 页面刚出现不会无故闪；只有 loading 翻转才动。
private const val SegmentTabActionCrossfadeMs = 200

// 底部药丸两侧的动作圆：与 SegmentTabRow 同高同材质（纯色 / 质感颗粒描边 / 液态玻璃）；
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
    val surfaceEngine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val surfaceMod = if (surfaceEngine.navUsesGlass) {
        Modifier.liquidGlassNavBar(backdrop = LocalTabsGlassBackdrop.current)
    } else {
        val barStyle = surfaceEngine.surface(SurfaceSlot.BottomBar, null)
            .copy(elevation = Dimens.segmentTabElevation)
        Modifier.surface(barStyle, pillShape)
    }
    Box(
        modifier = modifier
            .size(Dimens.segmentTabActionSize)
            .then(surfaceMod),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(pillShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = loading,
                animationSpec = mioTween(SegmentTabActionCrossfadeMs),
                label = "SegmentTabActionLoading",
            ) { spinning ->
                if (spinning) {
                    MioLoadingIndicator(
                        size = SegmentTabActionIconSize,
                        strokeWidth = MaterialTheme.mioBorders.strong,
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
                                MaterialTheme.textColors.link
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
