package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.OutlinedTextField as M3OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SwipeToDismissBox as M3SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Tab as M3Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DisabledControlAlpha
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.EinkLineThickness
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val EinkMenuItemMinHeight = 44.dp
private val EinkTabIndicatorHeight = 2.dp
private val EinkAccentSquareSize = 6.dp

@Composable
internal fun devEinkFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val border = engine.dividerColor()
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = scheme.surface,
        unfocusedContainerColor = scheme.surface,
        disabledContainerColor = scheme.surfaceVariant,
        focusedTextColor = scheme.onSurface,
        unfocusedTextColor = scheme.onSurface,
        disabledTextColor = scheme.onSurfaceVariant,
        cursorColor = scheme.onSurface,
        focusedBorderColor = scheme.onSurface,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.onSurface,
        unfocusedLabelColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = scheme.onSurfaceVariant,
        unfocusedPlaceholderColor = scheme.onSurfaceVariant,
    )
}

@Composable
internal fun devEinkReadOnlyFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val border = engine.fieldReadOnlyBorderColor()
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = scheme.surfaceVariant,
        unfocusedContainerColor = scheme.surfaceVariant,
        disabledContainerColor = scheme.surfaceVariant,
        focusedTextColor = scheme.onSurfaceVariant,
        unfocusedTextColor = scheme.onSurfaceVariant,
        disabledTextColor = scheme.onSurfaceVariant,
        cursorColor = Color.Transparent,
        focusedBorderColor = border,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.onSurfaceVariant,
        unfocusedLabelColor = scheme.onSurfaceVariant,
        disabledLabelColor = scheme.onSurfaceVariant,
        focusedTrailingIconColor = scheme.onSurfaceVariant,
        unfocusedTrailingIconColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = scheme.onSurfaceVariant,
        unfocusedPlaceholderColor = scheme.onSurfaceVariant,
    )
}

@Composable
internal fun DevEinkDropdownMenuItemImpl(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    enabled: Boolean,
    colors: MenuItemColors?,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val fgFallback = if (enabled) scheme.onSurface else scheme.onSurfaceVariant
    val textColor = (if (enabled) colors?.textColor else colors?.disabledTextColor)?.takeOrElse { fgFallback } ?: fgFallback
    val leadingColor = (if (enabled) colors?.leadingIconColor else colors?.disabledLeadingIconColor)?.takeOrElse { fgFallback } ?: fgFallback
    val trailingColor = (if (enabled) colors?.trailingIconColor else colors?.disabledTrailingIconColor)?.takeOrElse { fgFallback } ?: fgFallback
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DisabledControlAlpha)
            .defaultMinSize(minHeight = EinkMenuItemMinHeight)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides leadingColor) { leadingIcon() }
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            CompositionLocalProvider(LocalContentColor provides textColor) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { text() }
            }
        }
        if (trailingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides trailingColor) { trailingIcon() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkScrollableTabRowImpl(
    selectedTabIndex: Int,
    modifier: Modifier,
    scrollState: ScrollState?,
    containerColor: Color,
    contentColor: Color,
    edgePadding: Dp,
    indicator: (@Composable TabIndicatorScope.() -> Unit)?,
    divider: (@Composable () -> Unit)?,
    tabs: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else scheme.onSurface
    val resolvedIndicator: @Composable TabIndicatorScope.() -> Unit = indicator ?: {
        Box(
            modifier = Modifier
                .tabIndicatorOffset(selectedTabIndex, matchContentSize = false)
                .height(EinkTabIndicatorHeight)
                .background(resolvedContentColor, RectangleShape),
        )
    }
    val resolvedDivider: @Composable () -> Unit = divider ?: { DevEinkControlRenderer.Divider() }
    PrimaryScrollableTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        scrollState = scrollState ?: rememberScrollState(),
        containerColor = containerColor,
        contentColor = resolvedContentColor,
        edgePadding = edgePadding,
        indicator = resolvedIndicator,
        divider = resolvedDivider,
        tabs = tabs,
    )
}

@Composable
internal fun DevEinkTabImpl(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    @Suppress("UNUSED_PARAMETER") shape: Shape?,
    text: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    selectedContentColor: Color,
    unselectedContentColor: Color,
    interactionSource: MutableInteractionSource?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val selBg = if (selected) scheme.onSurface else Color.Transparent
    val selFg = if (selectedContentColor != Color.Unspecified) selectedContentColor else scheme.surface
    val unselFg = if (unselectedContentColor != Color.Unspecified) unselectedContentColor else scheme.onSurface
    M3Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.background(selBg, RectangleShape),
        enabled = enabled,
        text = text,
        icon = icon,
        selectedContentColor = selFg,
        unselectedContentColor = unselFg,
        interactionSource = interactionSource,
    )
}

@Composable
internal fun DevEinkOutlinedTextFieldImpl(
    state: TextFieldState,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle?,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    isError: Boolean,
    outputTransformation: OutputTransformation?,
    keyboardOptions: KeyboardOptions,
    lineLimits: TextFieldLineLimits,
    scrollState: ScrollState?,
    @Suppress("UNUSED_PARAMETER") shape: Shape?,
    colors: TextFieldColors?,
) {
    M3OutlinedTextField(
        state = state,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle ?: LocalTextStyle.current,
        label = label?.let { slot -> { slot() } },
        placeholder = placeholder,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        outputTransformation = outputTransformation,
        keyboardOptions = keyboardOptions,
        lineLimits = lineLimits,
        scrollState = scrollState ?: rememberScrollState(),
        shape = RectangleShape,
        colors = colors ?: if (readOnly) devEinkReadOnlyFieldColors() else devEinkFieldColors(),
    )
}

@Composable
internal fun DevEinkTextFieldFrameImpl(
    modifier: Modifier,
    label: String?,
    labelStyle: TextStyle?,
    supportingText: String?,
    content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit,
) {
    val inlineLabel: (@Composable () -> Unit)? = label?.let { l ->
        { if (labelStyle != null) Text(l, style = labelStyle) else Text(l) }
    }
    val inlineSupporting: (@Composable () -> Unit)? = supportingText?.let { s -> { Text(s) } }
    content(modifier, inlineLabel, inlineSupporting)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkExposedDropdownFieldImpl(
    label: String,
    valueKey: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val isForeground = LocalNavForeground.current
    LaunchedEffect(expanded, isForeground) {
        if (expanded && !isForeground) expanded = false
    }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled && isForeground,
        onExpandedChange = { if (enabled && isForeground) expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        DevEinkControlRenderer.TextFieldFrame(
            modifier = Modifier.fillMaxWidth(),
            label = label,
            shape = RectangleShape,
        ) { fieldModifier, inlineLabel, _ ->
            M3OutlinedTextField(
                value = options.firstOrNull { it.first == valueKey }?.second ?: valueKey,
                onValueChange = {},
                readOnly = true,
                enabled = enabled,
                label = inlineLabel,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = fieldModifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                shape = RectangleShape,
                colors = devEinkFieldColors(),
            )
        }
        val dialogStyle = engine.surface(SurfaceSlot.DialogSurface, null)
        ExposedDropdownMenu(
            expanded = expanded && enabled && isForeground,
            onDismissRequest = { expanded = false },
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.surface(dialogStyle, RectangleShape, hazeState = null)) {
                options.forEachIndexed { idx, (key, text) ->
                    val selected = key == valueKey
                    if (idx > 0) DevEinkControlRenderer.Divider()
                    DevEinkControlRenderer.DropdownMenuItem(
                        text = {
                            Text(
                                text = text,
                                color = if (selected) scheme.surface else scheme.onSurface,
                            )
                        },
                        modifier = Modifier.background(
                            if (selected) scheme.onSurface else scheme.surface,
                            RectangleShape,
                        ),
                        trailingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                    contentDescription = null,
                                    tint = scheme.surface,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onValueChange(key)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkSwipeToDismissBoxImpl(
    state: SwipeToDismissBoxState,
    backgroundContent: @Composable RowScope.() -> Unit,
    modifier: Modifier,
    enableDismissFromStartToEnd: Boolean,
    enableDismissFromEndToStart: Boolean,
    gesturesEnabled: Boolean,
    content: @Composable RowScope.() -> Unit,
) {
    M3SwipeToDismissBox(
        state = state,
        backgroundContent = backgroundContent,
        modifier = modifier,
        enableDismissFromStartToEnd = enableDismissFromStartToEnd,
        enableDismissFromEndToStart = enableDismissFromEndToStart,
        gesturesEnabled = gesturesEnabled,
        content = content,
    )
}

@Composable
internal fun DevEinkAccentIndicatorImpl(color: Color, modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val resolvedColor = if (color != Color.Unspecified) color else scheme.onSurface
    Box(
        modifier = modifier
            .size(EinkAccentSquareSize)
            .background(resolvedColor, RectangleShape)
            .border(EinkLineThickness, scheme.onSurface, RectangleShape),
    )
}
