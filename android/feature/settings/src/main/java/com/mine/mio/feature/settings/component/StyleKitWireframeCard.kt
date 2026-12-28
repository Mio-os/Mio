package com.mine.mio.feature.settings.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

private val StyleCardPadding = 12.dp
private val StyleCardSelectedBorder = 2.dp
private val StyleCardIdleBorder = 1.dp
private const val StyleCardIdleBorderAlpha = 0.55f
private const val StyleCardBadgeAlpha = 0.14f
private val StyleCardCheckBadgeSize = 20.dp
private val StyleCardCheckIconSize = 13.dp

// 单个 UI 风格预览卡：完全委托各 StylePack 自持的 PreviewCard(palette, isDark) 渲染缩略图，零具体风格穷举。
@Composable
internal fun StyleKitWireframeCard(
    pack: StylePack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalDarkMode.current
    val shapes = LocalMioStyleKit.current.shapes
    val shape = shapes.shapeFor(shapes.groupOuterCorner)
    val engine = LocalSurfaceEngine.current
    val containerColor = engine.cardContainerColor(scheme.surfaceBright)
    val border = BorderStroke(
        width = if (selected) StyleCardSelectedBorder else StyleCardIdleBorder,
        color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = StyleCardIdleBorderAlpha),
    )

    Surface(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(StyleCardPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            pack.PreviewCard(palette = scheme, isDark = isDark)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Text(
                    text = pack.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(StyleCardCheckBadgeSize)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = StyleCardBadgeAlpha)),
                    ) {
                        Icon(
                            imageVector = AppIcons.Settings_Check,
                            contentDescription = stringResource(R.string.settings_style_active_badge),
                            tint = scheme.primary,
                            modifier = Modifier.size(StyleCardCheckIconSize),
                        )
                    }
                }
            }
            Text(
                text = pack.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun StyleKitWireframeCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            StylePackRegistry.builtIn.chunked(2).forEachIndexed { rowIdx, rowPacks ->
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    rowPacks.forEachIndexed { colIdx, pack ->
                        StyleKitWireframeCard(
                            pack = pack,
                            selected = rowIdx == 0 && colIdx == 0,
                            onClick = {},
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
