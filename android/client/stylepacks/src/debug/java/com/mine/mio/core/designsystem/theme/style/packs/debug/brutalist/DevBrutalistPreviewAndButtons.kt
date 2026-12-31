package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.currentBrutalistBorderWidth
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val BrutalistButtonMinHeight = 40.dp
private val BrutalistPillPadH = 10.dp
private val BrutalistPillPadV = 4.dp
private val BrutalistPreviewPadS = 8.dp
private val BrutalistPreviewHeight = 104.dp
private val BrutalistPreviewBorder = 2.dp
private val BrutalistPreviewShadow = 3.dp
private val BrutalistPreviewBannerHeight = 16.dp
private val BrutalistPreviewRowHeight = 18.dp
private val BrutalistPreviewDockHeight = 14.dp
private val BrutalistPreviewGap = 5.dp

private val PreviewDarkPaper = Color(0xFF141414)
private val PreviewLightPaper = Color(0xFFFFF8D6)
private val PreviewAccentYellow = Color(0xFFFFE600)
private val PreviewDarkCard = Color(0xFF1F1F1F)

internal fun resolveBrutalistButtonContainer(
    colors: ButtonColors?,
    enabled: Boolean,
    fallback: Color,
): Color {
    val raw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    return raw?.takeIf { it != Color.Unspecified && it.alpha > 0f } ?: fallback
}

internal fun resolveBrutalistButtonContent(
    colors: ButtonColors?,
    enabled: Boolean,
    fallback: Color,
): Color {
    val raw = if (enabled) colors?.contentColor else colors?.disabledContentColor
    return raw?.takeOrElse { fallback } ?: fallback
}

@Composable
internal fun DevBrutalistSurfaceButton(
    slot: SurfaceSlot,
    containerColor: Color,
    contentColor: Color,
    borderOverride: BorderStroke?,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val interaction = remember { MutableInteractionSource() }
    val baseStyle = engine.surface(slot, null).copy(fill = SurfaceFill.Solid(containerColor))
    val style = if (borderOverride != null) {
        baseStyle.copy(stroke = null, rimStroke = null)
    } else {
        baseStyle
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = BrutalistButtonMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .surface(style, shape, hazeState = null)
            .then(if (borderOverride != null) Modifier.border(borderOverride, shape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun DevBrutalistValuePillImpl(text: String, modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderWidth = currentBrutalistBorderWidth()
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    Box(
        modifier = modifier
            .background(scheme.primaryContainer, RectangleShape)
            .border(borderWidth, borderColor, RectangleShape)
            .padding(horizontal = BrutalistPillPadH, vertical = BrutalistPillPadV),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = scheme.onPrimaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DevBrutalistPreviewCard(
    @Suppress("UNUSED_PARAMETER") palette: ColorScheme,
    isDark: Boolean,
) {
    val paper = if (isDark) PreviewDarkPaper else PreviewLightPaper
    val ink = if (isDark) PreviewAccentYellow else Color.Black
    val cardBg = if (isDark) PreviewDarkCard else Color.White
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrutalistPreviewHeight)
            .background(paper, RectangleShape)
            .border(BrutalistPreviewBorder, ink, RectangleShape)
            .padding(BrutalistPreviewPadS),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrutalistPreviewBannerHeight)
                    .background(PreviewAccentYellow, RectangleShape)
                    .border(BrutalistPreviewBorder, ink, RectangleShape),
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .offset(x = BrutalistPreviewShadow, y = BrutalistPreviewShadow)
                        .background(ink, RectangleShape),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(BrutalistPreviewRowHeight)
                        .background(cardBg, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(BrutalistPreviewGap),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(BrutalistPreviewDockHeight)
                        .background(cardBg, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(BrutalistPreviewDockHeight)
                        .background(PreviewAccentYellow, RectangleShape)
                        .border(BrutalistPreviewBorder, ink, RectangleShape),
                )
            }
        }
    }
}
