package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.styleColors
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.SwitchTrackHeight
import com.mine.mio.core.designsystem.component.SwitchTrackWidth
import com.mine.mio.core.designsystem.component.UnifiedShellCardGroup
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle

internal val EinkLineThickness = 1.dp
private val EinkButtonMinHeight = 40.dp
private val EinkSwitchPad = 3.dp
private val EinkSwitchThumbSize = 20.dp
private val EinkPreviewHeight = 104.dp
private val EinkPreviewHeaderHeight = 12.dp
private val EinkPreviewLineHeight = 2.dp
private val EinkPreviewRowHeight = 20.dp
private val EinkPreviewBarHeight = 14.dp

@Immutable
internal object DevEinkControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ) {
        val ink = MaterialTheme.styleColors.colorScheme.onSurface
        val paper = MaterialTheme.styleColors.colorScheme.surface
        val travel = SwitchTrackWidth - EinkSwitchPad * 2 - EinkSwitchThumbSize
        val interaction = remember { MutableInteractionSource() }
        val toggleMod = if (onCheckedChange != null) {
            Modifier.toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
                onValueChange = onCheckedChange,
            )
        } else {
            Modifier
        }
        Box(
            modifier = modifier
                .alpha(if (enabled) 1f else DisabledControlAlpha)
                .size(width = SwitchTrackWidth, height = SwitchTrackHeight)
                .mioPressFeedback(interaction, enabled = enabled)
                .background(if (checked) ink else paper, RectangleShape)
                .border(EinkLineThickness, ink, RectangleShape)
                .then(toggleMod)
                .padding(EinkSwitchPad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = if (checked) travel else 0.dp)
                    .size(EinkSwitchThumbSize)
                    .background(if (checked) paper else ink, RectangleShape),
            )
        }
    }

    @Composable
    override fun Button(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.primary)
        val fg = resolveEinkContent(colors, enabled, scheme.onPrimary)
        EinkFlatButton(bg, fg, null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.surface)
        val fg = resolveEinkContent(colors, enabled, scheme.onSurface)
        EinkFlatButton(bg, fg, null, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        border: BorderStroke?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        val scheme = MaterialTheme.styleColors.colorScheme
        val bg = resolveEinkContainer(colors, enabled, scheme.surface)
        val fg = resolveEinkContent(colors, enabled, scheme.onSurface)
        EinkFlatButton(bg, fg, border, onClick, modifier, enabled, shape ?: RectangleShape, contentPadding, content)
    }

    @Composable
    override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        val resolvedThickness = if (thickness != Dp.Unspecified) thickness else EinkLineThickness
        val resolvedColor = if (color != Color.Unspecified) {
            color
        } else {
            LocalSurfaceEngine.current.dividerColor()
        }
        Box(modifier = modifier.fillMaxWidth().height(resolvedThickness).background(resolvedColor))
    }

    @Composable
    override fun CardGroup(
        modifier: Modifier,
        title: (@Composable () -> Unit)?,
        titleAction: (@Composable () -> Unit)?,
        outerCorner: Dp?,
        content: CardGroupScope.() -> Unit,
    ) {
        UnifiedShellCardGroup(
            modifier = modifier,
            title = title,
            titleAction = titleAction,
            outerCorner = null,
            divider = { Divider() },
            content = content,
        )
    }

    @Composable
    override fun groupedCardShape(
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        isPressed: Boolean,
    ): Shape = RectangleShape

    @Composable
    override fun selectedEntityCardStyle(): SurfaceStyle =
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
}

private fun resolveEinkContainer(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.containerColor else colors?.disabledContainerColor
    return raw?.takeOrElse { fallback } ?: fallback
}

private fun resolveEinkContent(colors: ButtonColors?, enabled: Boolean, fallback: Color): Color {
    val raw = if (enabled) colors?.contentColor else colors?.disabledContentColor
    return raw?.takeOrElse { fallback } ?: fallback
}

@Composable
private fun EinkFlatButton(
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
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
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
            .padding(Dimens.spacingS),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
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
