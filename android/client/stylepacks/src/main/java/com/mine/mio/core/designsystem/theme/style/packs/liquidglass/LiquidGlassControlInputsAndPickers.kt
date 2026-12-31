package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DatePicker as M3DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField as M3OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwipeToDismissBox as M3SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePicker as M3TimePicker
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private const val LgPlaceholderAlpha = 0.6f

@Composable
internal fun liquidGlassEditorFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val container = engine.fieldContainerColor()
    val border = engine.fieldBorderColor()
    val focusedBorder = engine.fieldFocusedBorderColor()
    val placeholder = scheme.outline.copy(alpha = LgPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = scheme.onSurface,
        unfocusedTextColor = scheme.onSurface,
        disabledTextColor = scheme.outline,
        cursorColor = scheme.primary,
        focusedBorderColor = focusedBorder,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.primary,
        unfocusedLabelColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = placeholder,
        unfocusedPlaceholderColor = placeholder,
    )
}

@Composable
internal fun liquidGlassReadOnlyEditorFieldColors(): TextFieldColors {
    val engine = LocalSurfaceEngine.current
    val scheme = MaterialTheme.styleColors.colorScheme
    val container = engine.fieldContainerColor()
    val border = engine.fieldReadOnlyBorderColor()
    val placeholder = scheme.outline.copy(alpha = LgPlaceholderAlpha)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        focusedTextColor = scheme.outline,
        unfocusedTextColor = scheme.outline,
        disabledTextColor = scheme.outline,
        cursorColor = Color.Transparent,
        focusedBorderColor = border,
        unfocusedBorderColor = border,
        disabledBorderColor = border,
        focusedLabelColor = scheme.outline,
        unfocusedLabelColor = scheme.outline,
        disabledLabelColor = scheme.outline,
        focusedTrailingIconColor = scheme.onSurfaceVariant,
        unfocusedTrailingIconColor = scheme.onSurfaceVariant,
        focusedPlaceholderColor = placeholder,
        unfocusedPlaceholderColor = placeholder,
    )
}

@Composable
internal fun LiquidGlassOutlinedTextFieldImpl(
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
    shape: Shape?,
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
        shape = shape ?: MaterialTheme.mioShapes.control,
        colors = colors ?: if (readOnly) liquidGlassReadOnlyEditorFieldColors() else liquidGlassEditorFieldColors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassExposedDropdownFieldImpl(
    label: String,
    valueKey: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val fieldShape = MaterialTheme.mioShapes.control
    val engine = LocalSurfaceEngine.current
    val isForeground = LocalNavForeground.current
    LaunchedEffect(expanded, isForeground) {
        if (expanded && !isForeground) expanded = false
    }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled && isForeground,
        onExpandedChange = { if (enabled && isForeground) expanded = !expanded },
        modifier = modifier.fillMaxWidth(),
    ) {
        LiquidGlassControlRenderer.TextFieldFrame(
            modifier = Modifier.fillMaxWidth(),
            label = label,
            shape = fieldShape,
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
                shape = fieldShape,
                colors = liquidGlassEditorFieldColors(),
            )
        }
        val dialogStyle = engine.surface(SurfaceSlot.DialogSurface, null)
        val shadowPad = liquidGlassOuterShadowPadding(dialogStyle.outerShadows)
        ExposedDropdownMenu(
            expanded = expanded && enabled && isForeground,
            onDismissRequest = { expanded = false },
            shape = RectangleShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(modifier = Modifier.padding(shadowPad)) {
                Column(
                    modifier = Modifier
                        .surface(dialogStyle, fieldShape)
                        .clip(fieldShape),
                ) {
                    options.forEach { (key, text) ->
                        val selected = key == valueKey
                        LiquidGlassControlRenderer.DropdownMenuItem(
                            text = {
                                Text(
                                    text = text,
                                    color = if (selected) MaterialTheme.styleColors.colorScheme.primary else Color.Unspecified,
                                )
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                                        contentDescription = null,
                                        tint = MaterialTheme.styleColors.colorScheme.primary,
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
}

@Composable
internal fun LiquidGlassTextFieldFrameImpl(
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
internal fun LiquidGlassDatePickerImpl(
    state: DatePickerState,
    modifier: Modifier,
    colors: DatePickerColors?,
) {
    M3DatePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: DatePickerDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassTimePickerImpl(
    state: TimePickerState,
    modifier: Modifier,
    colors: TimePickerColors?,
) {
    M3TimePicker(
        state = state,
        modifier = modifier,
        colors = colors ?: TimePickerDefaults.colors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassSwipeToDismissBoxImpl(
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
