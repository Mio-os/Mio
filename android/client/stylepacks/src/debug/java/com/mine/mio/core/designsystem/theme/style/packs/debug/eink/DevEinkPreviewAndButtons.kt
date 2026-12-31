package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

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
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.packs.debug.EinkLineThickness
import com.mine.mio.core.designsystem.theme.styleColors

private val EinkButtonMinHeight = 40.dp
private val EinkPreviewPadS = 8.dp
private val EinkPreviewPadXs = 4.dp
private val EinkPreviewHeight = 104.dp
private val EinkPreviewHeaderHeight = 12.dp
private val EinkPreviewLineHeight = 2.dp
private val EinkPreviewRowHeight = 20.dp
private val EinkPreviewBarHeight = 14.dp
private const val EinkIndeterminateInnerRatio = 0.45f

internal fun resolveDevEinkContainer(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    return raw?.takeOrElse { fallback } ?: fallback
}

internal fun resolveDevEinkContent(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.contentColor else colors?.disabledContentColor
    return raw?.takeOrElse { fallback } ?: fallback
}

@Composable
internal fun DevEinkStaticIndeterminateIndicator(
    modifier: Modifier,
    ink: Color,
    paper: Color,
    borderWidth: Dp,
) {
    Box(
        modifier = modifier
            .background(paper, RectangleShape)
            .drawBehind {
                val side = minOf(size.width, size.height) * EinkIndeterminateInnerRatio
                drawRect(
                    color = ink,
                    topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f),
                    size = Size(side, side),
                )
            }
            .border(borderWidth, ink, RectangleShape),
    )
}

@Composable
internal fun DevEinkFlatButton(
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
    val interaction = remember { MutableInteractionSource() }
    val borderMod = if (borderOverride != null) {
        Modifier.border(borderOverride, shape)
    } else {
        Modifier.border(EinkLineThickness, MaterialTheme.styleColors.colorScheme.outline, shape)
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = EinkButtonMinHeight)
            .mioPressFeedback(interaction, enabled = enabled)
            .background(containerColor, shape)
            .then(borderMod)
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
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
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
internal fun DevEinkPreviewCard(
    @Suppress("UNUSED_PARAMETER") palette: ColorScheme,
    isDark: Boolean,
) {
    val paper = if (isDark) Color.Black else Color.White
    val ink = if (isDark) Color.White else Color.Black
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(EinkPreviewHeight)
            .background(paper, RectangleShape)
            .border(EinkLineThickness, ink, RectangleShape)
            .padding(EinkPreviewPadS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(EinkPreviewPadXs)) {
            Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewHeaderHeight).border(EinkLineThickness, ink, RectangleShape))
            Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewLineHeight).background(ink))
        }
        Box(modifier = Modifier.fillMaxWidth().height(EinkPreviewRowHeight).border(EinkLineThickness, ink, RectangleShape))
        Row(
            modifier = Modifier.fillMaxWidth().height(EinkPreviewBarHeight).border(EinkLineThickness, ink, RectangleShape),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(ink))
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(paper))
            Box(modifier = Modifier.weight(1f).fillMaxSize().background(paper))
        }
    }
}
