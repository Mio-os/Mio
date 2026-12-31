package com.mine.mio.core.designsystem.theme.style

import androidx.collection.intListOf
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog as M3AlertDialog
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Checkbox as M3Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CircularProgressIndicator as M3CircularProgressIndicator
import androidx.compose.material3.DatePicker as M3DatePicker
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalButton as M3FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItem as M3ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.ModalNavigationDrawer as M3ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.OutlinedIconButton as M3OutlinedIconButton
import androidx.compose.material3.OutlinedTextField as M3OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton as M3RadioButton
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.Scaffold as M3Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Slider as M3Slider
import androidx.compose.material3.SwipeToDismissBox as M3SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Switch as M3Switch
import androidx.compose.material3.Tab as M3Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePicker as M3TimePicker
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.TopAppBar as M3TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioSurfaceDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.component.computeDialogOuterShadowPadding
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.HazeState

/** Test-only headless icon pack for `:client:designsystem` unit tests. */
internal open class TestIconPack : MioIconPack {
    private val cache: Map<MioIconKey, ImageVector> = MioIconKey.entries.associateWith { key ->
        ImageVector.Builder(
            name = "TestIcon_${key.name}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) { moveTo(2f, 2f); lineTo(22f, 2f); lineTo(22f, 22f); lineTo(2f, 22f); close() }
        }.build()
    }
    override fun resolve(key: MioIconKey): ImageVector = cache.getValue(key)
}

@OptIn(ExperimentalMaterial3Api::class)
private val TestAnchoredMenuPos = MenuAnchorPosition.Custom(
    xCandidates = { intListOf((windowSize.width - menuSize.width) / 2) },
    yCandidates = { intListOf(anchorBounds.bottom, anchorBounds.top - menuSize.height) },
)

/** Test-only minimal control renderer for `:client:designsystem` unit tests (open for spy subclasses). */
internal open class TestControlRenderer : MioControlRenderer {
    @Composable override fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean) {
        M3Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled)
    }
    @Composable override fun Button(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        M3Button(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = contentPadding, content = content)
    }
    @Composable override fun TonalButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        M3FilledTonalButton(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = contentPadding, content = content)
    }
    @Composable override fun OutlinedButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        M3OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = contentPadding, content = content)
    }
    @Composable override fun TextButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        M3TextButton(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = contentPadding, content = content)
    }
    @Composable override fun IconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, colors: IconButtonColors?, content: @Composable () -> Unit) {
        M3IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
    @Composable override fun FilledIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean, shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit) {
        M3FilledIconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
    @Composable override fun FilledTonalIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) {
        M3FilledTonalIconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
    @Composable override fun OutlinedIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) {
        M3OutlinedIconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
    @Composable override fun ListItem(headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp) {
        M3ListItem(
            headlineContent = headlineContent, modifier = modifier, overlineContent = overlineContent,
            supportingContent = supportingContent, leadingContent = leadingContent, trailingContent = trailingContent,
            colors = colors ?: ListItemDefaults.colors(), tonalElevation = tonalElevation, shadowElevation = shadowElevation,
        )
    }
    @Composable override fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset, scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?, properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit) {
        if (expanded) Column(modifier = modifier, content = content)
    }
    @Composable override fun DropdownMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier, leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?) {
        M3DropdownMenuItem(text = text, onClick = onClick, modifier = modifier, leadingIcon = leadingIcon, trailingIcon = trailingIcon, enabled = enabled, contentPadding = contentPadding)
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun ScrollableTabRow(selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color, contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?, divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit) {
        PrimaryScrollableTabRow(selectedTabIndex = selectedTabIndex, modifier = modifier, containerColor = containerColor, edgePadding = edgePadding, tabs = tabs)
    }
    @Composable override fun Tab(selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?) {
        M3Tab(selected = selected, onClick = onClick, modifier = modifier, enabled = enabled, text = text, icon = icon)
    }
    @Composable override fun OutlinedTextField(state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?, label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?, keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?, shape: Shape?, colors: TextFieldColors?) {
        M3OutlinedTextField(
            state = state, modifier = modifier, enabled = enabled, readOnly = readOnly,
            label = label?.let { fn -> { fn() } },
            placeholder = placeholder, trailingIcon = trailingIcon, supportingText = supportingText,
            isError = isError, outputTransformation = outputTransformation, keyboardOptions = keyboardOptions,
            lineLimits = lineLimits, scrollState = scrollState ?: rememberScrollState(),
        )
    }
    @Composable override fun ExposedDropdownField(label: String, valueKey: String, options: List<Pair<String, String>>, onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean) {
        Text(text = options.firstOrNull { it.first == valueKey }?.second ?: valueKey, modifier = modifier)
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) {
        M3DatePicker(state = state, modifier = modifier, colors = colors ?: DatePickerDefaults.colors())
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) {
        M3TimePicker(state = state, modifier = modifier, colors = colors ?: TimePickerDefaults.colors())
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun SwipeToDismissBox(state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier, enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean, content: @Composable RowScope.() -> Unit) {
        M3SwipeToDismissBox(
            state = state, backgroundContent = backgroundContent, modifier = modifier,
            enableDismissFromStartToEnd = enableDismissFromStartToEnd, enableDismissFromEndToStart = enableDismissFromEndToStart,
            gesturesEnabled = gesturesEnabled, content = content,
        )
    }
    @Composable override fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?) {
        M3Checkbox(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled)
    }
    @Composable override fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?) {
        M3RadioButton(selected = selected, onClick = onClick, modifier = modifier, enabled = enabled)
    }
    @Composable override fun Divider(modifier: Modifier, thickness: Dp, color: Color) {
        HorizontalDivider(modifier = modifier)
    }
    @Composable override fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?) {
        Row(modifier = modifier.clickable(enabled = enabled, onClick = onClick)) { leadingIcon?.invoke(); label() }
    }
    @Composable override fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean, valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?) {
        M3Slider(value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled, valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished)
    }
    @Composable override fun <T> SingleChoiceSegmented(options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier, fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String) {
        Row(modifier = if (fullWidth) modifier.fillMaxWidth() else modifier) {
            options.forEach { option ->
                val itemMod = if (fullWidth) Modifier.weight(1f) else Modifier
                Box(modifier = itemMod.clickable(enabled = selectable(option)) { onSelect(option) }.padding(8.dp)) { Text(label(option)) }
            }
        }
    }
    @Composable override fun <T> MultiChoiceSegmented(options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit, modifier: Modifier, label: @Composable (T) -> String) {
        Row(modifier = modifier.fillMaxWidth()) {
            options.forEach { option ->
                Box(modifier = Modifier.weight(1f).clickable { onToggle(option, option !in selected) }.padding(8.dp)) { Text(label(option)) }
            }
        }
    }
    @Composable override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) {
        val resolved = if (color != Color.Unspecified) color else MaterialTheme.styleColors.colorScheme.primary
        M3CircularProgressIndicator(modifier = modifier.size(size), color = resolved, strokeWidth = strokeWidth)
    }
    @Composable override fun CircularProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color) { Box(modifier.size(24.dp)) }
    @Composable override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) { Box(modifier.fillMaxWidth()) }
    @Composable override fun TextFieldFrame(modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?, content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit) {
        Box(modifier = modifier) { content(Modifier, label?.let { { Text(it) } }, supportingText?.let { { Text(it) } }) }
    }
    @Composable override fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties) {
        val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.overlay
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
        M3AlertDialog(
            onDismissRequest = onDismissRequest, confirmButton = confirmButton,
            modifier = modifier.surface(surfaceStyle, resolvedShape), dismissButton = dismissButton,
            icon = icon, title = title, text = text, shape = resolvedShape, properties = properties,
        )
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun ModalBottomSheet(onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?, containerColor: Color?, dragHandle: (@Composable () -> Unit)?, contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties, content: @Composable ColumnScope.() -> Unit) {
        M3ModalBottomSheet(onDismissRequest = onDismissRequest, modifier = modifier, sheetState = sheetState ?: rememberModalBottomSheetState(), dragHandle = dragHandle, properties = properties, content = content)
    }
    @Composable override fun SheetDragHandle() { Box(Modifier.size(32.dp, 4.dp)) }
    @OptIn(ExperimentalFoundationApi::class)
    @Composable override fun CardGroup(modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?, outerCorner: Dp?, content: CardGroupScope.() -> Unit) {
        val entries = mutableListOf<@Composable () -> Unit>()
        object : CardGroupScope {
            override fun item(onClick: (() -> Unit)?, onLongClick: (() -> Unit)?, modifier: Modifier, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, headlineContent: @Composable () -> Unit) {
                entries += {
                    val clickMod = if (onClick != null || onLongClick != null) {
                        Modifier.combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick)
                    } else Modifier
                    ListItem(headlineContent = headlineContent, modifier = modifier.then(clickMod), supportingContent = supportingContent, leadingContent = leadingContent, trailingContent = trailingContent)
                }
            }
            override fun header(content: @Composable () -> Unit) { entries += content }
            override fun expandableItem(expanded: Boolean, onExpandedChange: (Boolean) -> Unit, modifier: Modifier, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, headlineContent: @Composable () -> Unit, expandedContent: @Composable () -> Unit) {
                entries += {
                    Column(modifier = modifier) {
                        Row(
                            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                                stateDescription = if (expanded) "已展开" else "已收起"
                                if (expanded) collapse { onExpandedChange(false); true } else expand { onExpandedChange(true); true }
                            }.clickable { onExpandedChange(!expanded) },
                        ) {
                            leadingContent?.invoke()
                            Column(Modifier.weight(1f)) { headlineContent(); supportingContent?.invoke() }
                            trailingContent?.invoke()
                        }
                        if (expanded) expandedContent()
                    }
                }
            }
        }.apply(content)
        Column(modifier = modifier) {
            if (title != null || titleAction != null) Row { title?.invoke(); titleAction?.invoke() }
            entries.forEach { it() }
        }
    }
    @Composable override fun SegmentTabRow(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int, position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?, glassBackdrop: Backdrop?) {
        Row(modifier = modifier.selectableGroup()) {
            tabs.forEachIndexed { index, label ->
                Box(modifier = Modifier.selectable(selected = index == selected, role = Role.Tab, onClick = { onSelect(index) })) {
                    Text(label)
                }
            }
        }
    }
    @Composable override fun ValuePill(text: String, modifier: Modifier) { Text(text = text, modifier = modifier) }
    @Composable override fun AccentIndicator(color: Color, modifier: Modifier) { Box(modifier.size(8.dp)) }
}

/** Test-only minimal composite renderer for `:client:designsystem` unit tests. */
internal open class TestCompositeRenderer : MioCompositeRenderer {
    @Composable override fun SnackbarHost(state: AppSnackbarState, modifier: Modifier, placement: AppSnackbarPlacement) {
        state.current?.let { Text(text = it.notice.message, modifier = modifier) }
    }
    @Composable override fun CompactTextField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier, monospace: Boolean, onFocus: () -> Unit) {
        Text(text = value.ifEmpty { placeholder }, modifier = modifier)
    }
    @OptIn(ExperimentalFoundationApi::class)
    @Composable override fun EntityCard(title: String, onClick: () -> Unit, modifier: Modifier, titleModifier: Modifier, subtitle: String?, badge: String?, iconType: BrandIconType?, iconImage: String?, iconModifier: Modifier, leading: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)?, onMore: (() -> Unit)?, moreContentDescription: String?, selected: Boolean, grouped: Boolean, isFirst: Boolean, isLast: Boolean, onLongClick: (() -> Unit)?, scrollableTitle: Boolean) {
        val kit = LocalMioStyleKit.current
        val engine = LocalSurfaceEngine.current
        val shape = kit.shapes.groupedItemShape(grouped = grouped, isFirst = isFirst, isLast = isLast)
        val slot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card
        val fg = if (selected) engine.selectedCardContentColor() else MaterialTheme.styleColors.colorScheme.onSurface
        CompositionLocalProvider(LocalContentColor provides fg) {
            Row(
                modifier = modifier.fillMaxWidth().surface(engine.surface(slot, null), shape).clip(shape)
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(12.dp),
            ) {
                leading?.invoke()
                Column(Modifier.weight(1f)) {
                    if (scrollableTitle) {
                        ScrollableSingleLineText(text = title, modifier = titleModifier)
                    } else {
                        Text(title, modifier = titleModifier)
                    }
                    subtitle?.let { Text(it) }
                    badge?.let { Text(it) }
                }
                trailing?.invoke()
            }
        }
    }
    @Composable override fun EntityOptionRow(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, subtitle: String?, icon: EntityIconSpec?, subtitleMaxLines: Int) {
        Row(modifier = modifier.fillMaxWidth().clickable(onClick = onClick).padding(8.dp)) {
            Column { Text(name); subtitle?.let { Text(it) } }
        }
    }
    @Composable override fun EntitySelectCircle(selected: Boolean, unselectedIcon: ImageVector, contentDescription: String, onSelect: () -> Unit, modifier: Modifier, loading: Boolean, enabled: Boolean) {
        Box(modifier.size(32.dp).clickable(enabled = enabled, onClick = onSelect))
    }
    @Composable override fun EntityIcon(name: String, modifier: Modifier, image: String?, type: BrandIconType?, style: EntityIconStyle, contentDescription: String?) {
        val sz = if (style.size != Dp.Unspecified) style.size else LocalMioStyleKit.current.baselines.avatarCompactSize
        Box(modifier.size(sz), contentAlignment = Alignment.Center) { Text(name.take(1)) }
    }
    @Composable override fun SettingsEntryItem(icon: ImageVector, headline: String, supporting: String, modifier: Modifier) {
        Column(modifier = modifier) { Text(headline); Text(supporting) }
    }
    @Composable override fun ConfirmDialog(title: String, message: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit, confirmColor: Color) {
        MioAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) }, confirmButton = { MioTextButton(onClick = onConfirm) { Text(confirmLabel) } })
    }
    @Composable override fun TextInputDialog(title: String, value: String, onValueChange: (String) -> Unit, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, label: String?, placeholder: String?, confirmEnabled: Boolean, keyboardType: KeyboardType, isError: Boolean, supportingText: String?) {
        MioAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(value) }, confirmButton = { MioTextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmLabel) } })
    }
    @Composable override fun SingleOptionPickerDialog(title: String, options: List<OptionPickerItem>, selectedId: String?, onSelect: (String) -> Unit, onDismiss: () -> Unit, selectedIds: Set<String>?) {
        MioAlertDialog(
            onDismissRequest = onDismiss, title = { Text(title) },
            text = { Column { if (options.isEmpty()) Text("暂无") else options.forEach { opt -> Text(opt.label, modifier = Modifier.clickable { onSelect(opt.id) }) } } },
            confirmButton = { MioTextButton(onClick = onDismiss) { Text("关闭") } },
        )
    }
    @Composable override fun WheelSheet(title: String, entries: List<String>, initialIndex: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
        Column { Text(title); entries.getOrNull(initialIndex)?.let { Text(it) } }
    }
    @Composable override fun EntityActionSheet(title: String, actions: List<SheetAction>, onDismiss: () -> Unit, avatarText: String?, avatarImage: String?, onAvatarClick: (() -> Unit)?) {
        Column { Text(title); actions.forEach { Text(it.label) } }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun SwipeDeleteCard(onDelete: () -> Unit, modifier: Modifier, secondaryAction: SwipeCardAction?, deleteContentDescription: String?, cancelContentDescription: String?, content: @Composable () -> Unit) {
        LocalMioStyleKit.current.controlRenderer.SwipeToDismissBox(
            state = rememberSwipeToDismissBoxState(),
            enableDismissFromStartToEnd = false,
            modifier = modifier,
            backgroundContent = {},
        ) { content() }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun AnchoredMenuPanel(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, hazeState: HazeState?, fixedHeight: Boolean, content: @Composable ColumnScope.() -> Unit) {
        if (!expanded || !LocalNavForeground.current) return
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        val pos = MenuDefaults.rememberDropdownMenuPopupPositionProvider(dropdownMenuAnchorPosition = TestAnchoredMenuPos)
        val winWidthPx = LocalWindowInfo.current.containerSize.width
        val baselines = LocalMioStyleKit.current.baselines
        val menuWidth = if (winWidthPx > 0) {
            with(LocalDensity.current) { 320.dp.coerceAtMost((winWidthPx.toDp() - baselines.pageSideInset * 2).coerceAtLeast(baselines.touchTargetMin)) }
        } else 320.dp
        DropdownMenuPopup(expanded = true, onDismissRequest = onDismissRequest, popupPositionProvider = pos, properties = PopupProperties(focusable = false)) {
            val shadowPad = computeDialogOuterShadowPadding(surfaceStyle.outerShadows)
            val shape = LocalMioStyleKit.current.shapes.overlay
            Box(modifier = modifier.padding(shadowPad)) {
                if (fixedHeight) {
                    Column(Modifier.size(menuWidth, 420.dp).surface(surfaceStyle, shape, hazeState).clip(shape), content = content)
                } else {
                    Column(Modifier.width(menuWidth).heightIn(max = 420.dp).surface(surfaceStyle, shape, hazeState).clip(shape).verticalScroll(rememberScrollState()), content = content)
                }
            }
        }
    }
    @Composable override fun AppPopover(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: Alignment?, offset: IntOffset, interceptOutsideTouch: Boolean, content: @Composable BoxScope.() -> Unit) {
        val foreground = LocalNavForeground.current
        LaunchedEffect(expanded, foreground) { if (expanded && !foreground) onDismiss() }
        if (alignment != null) {
            if (expanded && foreground) Box(modifier = modifier, content = content)
        } else {
            Box(modifier = modifier, content = content)
        }
    }
    @Composable override fun MorphPopup(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: MorphPopupAlignment, preferAbove: Boolean, hideAnchorWhileOpen: Boolean, cornerRadius: Dp, maxWidth: Dp, intrinsicWidth: Boolean, animateSizeChanges: Boolean, surfaceStyle: SurfaceStyle?, hazeState: HazeState?, anchorRectOverride: Rect?, anchor: @Composable () -> Unit, menuContent: @Composable ColumnScope.() -> Unit) {
        Column(modifier = modifier) { anchor(); if (expanded && LocalNavForeground.current) menuContent() }
    }
    @Composable override fun Badge(text: String, modifier: Modifier, pill: Boolean, banner: Boolean, actionLabel: String?, onAction: (() -> Unit)?) {
        Text(text = text, modifier = modifier)
    }
    @Composable override fun CornerCountBadge(count: Int, modifier: Modifier, color: Color) { if (count > 0) Text(count.toString(), modifier = modifier) }
    @Composable override fun ShimmerBox(modifier: Modifier, shape: Shape?) {
        val transition = rememberInfiniteTransition(label = "test_shimmer")
        val alpha = transition.animateFloat(
            initialValue = 0.25f, targetValue = 0.55f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
            label = "test_shimmer_alpha",
        ).value
        Box(modifier.background(MaterialTheme.styleColors.colorScheme.surfaceContainerHighest.copy(alpha = alpha)))
    }
    @Composable override fun EntityCardSkeletonList(modifier: Modifier, count: Int, grouped: Boolean, showSubtitle: Boolean, scrollable: Boolean, contentPadding: PaddingValues) {
        ShimmerBox(modifier.testTag(LOADABLE_SKELETON_TAG).padding(contentPadding).size(100.dp, 40.dp))
    }
    @Composable override fun CardGroupSkeleton(modifier: Modifier, groups: Int, rowsPerGroup: Int) {
        Box(modifier.testTag(LOADABLE_SKELETON_TAG).size(100.dp, 40.dp))
    }
    @Composable override fun DetailSection(title: String, actionLabel: String?, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) { Column { Text(title); content() } }
    @Composable override fun InsetCapsule(modifier: Modifier, content: @Composable RowScope.() -> Unit) { Row(modifier, content = content) }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun DatePickerDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties, content: @Composable ColumnScope.() -> Unit) {
        MioSurfaceDialog(onDismissRequest = onDismissRequest, modifier = modifier, shape = shape ?: LocalMioStyleKit.current.shapes.overlay, properties = properties) {
            Column { content(); Row { dismissButton?.invoke(); confirmButton() } }
        }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TimePickerDialog(state: TimePickerState, onDismissRequest: () -> Unit, onConfirm: (Int, Int) -> Unit, modifier: Modifier, title: String?, confirmText: String?, dismissText: String?, shape: Shape?, properties: DialogProperties) {
        MioAlertDialog(
            onDismissRequest = onDismissRequest, modifier = modifier, shape = shape ?: LocalMioStyleKit.current.shapes.overlay, properties = properties,
            title = title?.let { { Text(it) } }, text = { LocalMioStyleKit.current.controlRenderer.TimePicker(state = state) },
            confirmButton = { MioTextButton(onClick = { onConfirm(state.hour, state.minute); onDismissRequest() }) { Text(confirmText ?: "确定") } },
            dismissButton = { MioTextButton(onClick = onDismissRequest) { Text(dismissText ?: "取消") } },
        )
    }
    @Composable override fun StyleTuningPanel(schema: StyleTuningSchema, values: Map<String, StyleTuningValue>, onValueChange: (String, StyleTuningValue) -> Unit, onReset: () -> Unit, modifier: Modifier, title: String) {
        if (!schema.isEmpty()) Text(text = title, modifier = modifier)
    }
}

/** Test-only minimal page chrome renderer for `:client:designsystem` unit tests (open for spy subclasses). */
internal open class TestPageChromeRenderer : MioPageChromeRenderer {
    @Composable override fun SettingsPage(title: String, onBack: () -> Unit, bottomBar: (@Composable () -> Unit)?, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, content: @Composable ColumnScope.() -> Unit) {
        Column { Row { Text(title); topBarActions() }; content(); bottomBar?.invoke() }
    }
    @Composable override fun SettingsTabsPage(title: String, onBack: () -> Unit, tabs: List<String>?, selectedTab: Int, onTabSelect: (Int) -> Unit, topBarActions: @Composable RowScope.() -> Unit, bottomBarLeading: (@Composable () -> Unit)?, bottomBarTrailing: (@Composable () -> Unit)?, maxVisibleTabs: Int, contentSwipeEnabled: Boolean, content: @Composable ColumnScope.(Int) -> Unit) {
        Column { Row { Text(title); topBarActions() }; content(selectedTab) }
    }
    @Composable override fun TopLevelPage(title: String, bottomOverlayInset: Dp, modifier: Modifier, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, applyHorizontalPadding: Boolean, content: @Composable ColumnScope.(Dp, Dp) -> Unit) {
        Column(modifier = modifier) { Row { Text(title); topBarActions() }; content(0.dp, bottomOverlayInset) }
    }
    @Composable override fun HomeBottomBar(tabs: List<MioHomeNavTabItem>, selectedTabIndex: Int, centerAction: MioHomeNavCenterAction, pagerPosition: (() -> Float)?, glassBackdrop: Backdrop?, modifier: Modifier, defaultContent: @Composable () -> Unit) {
        Box(modifier = modifier) { defaultContent() }
    }
    @Composable override fun floatingNavChromeModifier(shape: Shape, glassBackdrop: Backdrop?): Modifier = Modifier
    @Composable override fun Scaffold(modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit, snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit, floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color, contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit) {
        val resolvedBg = if (containerColor != Color.Unspecified) containerColor else LocalSurfaceEngine.current.pageCanvasColor()
        val resolvedFg = if (contentColor != Color.Unspecified) contentColor else contentColorFor(resolvedBg)
        M3Scaffold(
            modifier = modifier, topBar = topBar, bottomBar = bottomBar, snackbarHost = snackbarHost,
            floatingActionButton = floatingActionButton, floatingActionButtonPosition = floatingActionButtonPosition,
            containerColor = resolvedBg, contentColor = resolvedFg,
            contentWindowInsets = contentWindowInsets ?: ScaffoldDefaults.contentWindowInsets, content = content,
        )
    }
    @Composable override fun ModalNavigationDrawer(drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?, gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit) {
        M3ModalNavigationDrawer(
            drawerContent = drawerContent, modifier = modifier,
            drawerState = drawerState ?: rememberDrawerState(DrawerValue.Closed),
            gesturesEnabled = gesturesEnabled,
            scrimColor = if (scrimColor != Color.Unspecified) scrimColor else DrawerDefaults.scrimColor,
            content = content,
        )
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TopAppBar(title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?, colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?) {
        M3TopAppBar(
            title = title, modifier = modifier, navigationIcon = navigationIcon, actions = actions,
            expandedHeight = expandedHeight, windowInsets = windowInsets ?: TopAppBarDefaults.windowInsets,
            colors = colors ?: TopAppBarDefaults.topAppBarColors(), scrollBehavior = scrollBehavior,
        )
    }
}

/** Test-only minimal chat stage renderer for `:client:designsystem` unit tests. */
internal open class TestChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = 56.dp
    @Composable override fun TopBar(topInsetHeight: Dp, hazeState: HazeState?, modifier: Modifier, leadingSlot: @Composable RowScope.() -> Unit, titleSlot: @Composable RowScope.() -> Unit, trailingSlot: @Composable RowScope.() -> Unit) {
        Row(modifier = modifier) { leadingSlot(); titleSlot(); trailingSlot() }
    }
    @Composable override fun MessageFrame(isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean, surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier, content: @Composable () -> Unit) {
        Box(modifier = modifier) { content() }
    }
    @Composable override fun ComposerChrome(hazeState: HazeState?, hasFocusedInput: Boolean, imeProgress: Float, modifier: Modifier, attachmentsSlot: @Composable () -> Unit, inputSlot: @Composable () -> Unit, bottomRowSlot: @Composable () -> Unit) {
        Column(modifier = modifier) { attachmentsSlot(); inputSlot(); bottomRowSlot() }
    }
    @Composable override fun DrawerChrome(modifier: Modifier, roundedEnd: Boolean, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier = modifier, content = content)
    }
    @Composable override fun TurnProcessPill(label: String, running: Boolean, expanded: Boolean, onClick: () -> Unit, modifier: Modifier, failed: Boolean, hazeState: HazeState?, leadingIcon: ImageVector?) {
        Text(text = label, modifier = modifier)
    }
}
