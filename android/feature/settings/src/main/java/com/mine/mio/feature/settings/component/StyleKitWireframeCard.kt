package com.mine.mio.feature.settings.component

import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.InkPackSlotMap
import com.mine.mio.core.designsystem.theme.InkPackSlotSpec
import com.mine.mio.core.designsystem.theme.InkTone
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.flowColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.theme.mioSpacing

private val PreviewOnlySolidInkSlots = InkPackSlotMap(
    heading = InkPackSlotSpec.Solid(InkTone.Primary),
    metric = InkPackSlotSpec.Solid(InkTone.Primary),
    assistant = InkPackSlotSpec.Solid(InkTone.Primary),
    thinking = InkPackSlotSpec.Solid(InkTone.Muted),
)

private val PreviewOnlyInkPlaceholder = InkPackDefinition(
    id = InkPackId.STANDARD,
    label = "Standard",
    scriptName = "Standard",
    stops = emptyList(),
    starAccent = null,
    backdrop = null,
    light = PreviewOnlySolidInkSlots,
    dark = PreviewOnlySolidInkSlots,
)

private val StyleCardPadding = 12.dp
private val StyleCardCheckBadgeSize = 20.dp
private val StyleCardCheckIconSize = 13.dp

// 单个 UI 风格预览卡：完全委托各 StylePack 自持的 PreviewCard(baseInput) 渲染缩略图，零具体风格穷举。
@Composable
internal fun StyleKitWireframeCard(
    pack: StylePack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    baseColorInput: BaseColorInput? = null,
) {
    val isDark = LocalDarkMode.current
    val context = LocalContext.current
    val catalog = rememberSettingsColorCatalog(null)
    val resolvedPreviewInput = baseColorInput ?: remember(catalog, context, isDark) {
        catalog?.resolveBaseColorInput(
            context = context,
            themeSettings = ThemeSettings(),
            isDark = isDark,
        )
    } ?: BaseColorInput(
        scheme = MaterialTheme.styleColors.colorScheme,
        textColors = MaterialTheme.textColors,
        extendColors = MaterialTheme.extendColors,
        codeHighlightColors = MaterialTheme.codeHighlightColors,
        flow = MaterialTheme.flowColors,
        ink = catalog?.findInkPack(InkPackId.STANDARD) ?: PreviewOnlyInkPlaceholder,
        isDark = isDark,
    )
    val shape = MaterialTheme.mioShapes.container
    val pillShape = MaterialTheme.mioShapes.pill
    val engine = LocalSurfaceEngine.current
    val cardSlot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card

    Box(
        modifier = modifier
            .testTag("style_preview_card_${pack.id}")
            .surface(engine.surface(cardSlot, null), shape)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(StyleCardPadding),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            pack.PreviewCard(baseInput = resolvedPreviewInput)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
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
                            .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
                            .clip(pillShape),
                    ) {
                        Icon(
                            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                            contentDescription = stringResource(R.string.settings_style_active_badge),
                            tint = engine.badgeContentColor(),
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
        val pack = LocalMioStyleKit.current
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                StyleKitWireframeCard(
                    pack = pack,
                    selected = true,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
                StyleKitWireframeCard(
                    pack = pack,
                    selected = false,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
