package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.SheetState
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.InkPackSlotMap
import com.mine.mio.core.designsystem.theme.InkPackSlotSpec
import com.mine.mio.core.designsystem.theme.InkTone
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.HazeState

private object PreviewDimens {
    val radiusXs = 4.dp; val smallCorner = 8.dp; val mediumCorner = 12.dp; val largeCorner = 16.dp
    val groupOuterCorner = 20.dp; val groupInnerCorner = 4.dp; val groupItemSpacing = 2.dp; val bubbleTailCorner = 6.dp
    val spacingXxs = 2.dp; val spacingXs = 4.dp; val spacingSm = 6.dp; val spacingS = 8.dp
    val spacingCompact = 10.dp; val spacingM = 12.dp; val spacingL = 16.dp; val spacingXl = 20.dp; val spacingXxl = 24.dp
    val pageSideInset = 16.dp; val pageBottomInset = 24.dp
    val iconXs = 14.dp; val iconSm = 16.dp; val iconSmMd = 18.dp; val iconMd = 20.dp; val iconLg = 24.dp
    val controlXs = 20.dp; val controlSm = 24.dp; val controlMd = 36.dp; val controlLg = 40.dp
    val createToolbarHeight = 40.dp; val dialogMaxWidthSm = 360.dp; val dialogMaxWidthMd = 400.dp
    val dialogMaxWidthLg = 420.dp; val popoverMaxHeight = 320.dp
    val borderHairline = 1.dp; val borderStrong = 2.dp
    val touchTargetMin = 44.dp; val dialogMinWidth = 280.dp; val anchorGap = 6.dp; val viewportEdgeGap = 12.dp
    val fabClearance = 88.dp; val bottomNavClearance = 74.dp; val segmentTabClearance = 76.dp
    val avatarSize = 40.dp; val avatarCompactSize = 32.dp; val topBarHeight = 56.dp; val dividerThickness = 1.dp
}

private const val PreviewReadOnlyBorderAlpha = 0.6f

private object PreviewIconPack : MioIconPack {
    private val cache: Map<MioIconKey, ImageVector> = MioIconKey.entries.associateWith { key ->
        ImageVector.Builder(
            name = "Preview_${key.name}",
            defaultWidth = PreviewDimens.iconLg,
            defaultHeight = PreviewDimens.iconLg,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) { moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close() }
        }.build()
    }
    override fun resolve(key: MioIconKey): ImageVector = cache.getValue(key)
}

private object PreviewControlRenderer : MioControlRenderer {
    @Composable override fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean) {
        Box(modifier.size(PreviewDimens.controlLg, PreviewDimens.controlSm))
    }
    @Composable override fun Button(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        Row(modifier.padding(contentPadding), content = content)
    }
    @Composable override fun TonalButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        Row(modifier.padding(contentPadding), content = content)
    }
    @Composable override fun OutlinedButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, border: BorderStroke?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        Row(modifier.padding(contentPadding), content = content)
    }
    @Composable override fun TextButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: ButtonColors?, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        Row(modifier.padding(contentPadding), content = content)
    }
    @Composable override fun IconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, colors: IconButtonColors?, content: @Composable () -> Unit) {
        Box(modifier.size(PreviewDimens.controlLg), contentAlignment = Alignment.Center) { content() }
    }
    @Composable override fun FilledIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean, shape: Shape?, colors: IconButtonColors?, content: @Composable () -> Unit) {
        Box(modifier.size(PreviewDimens.controlLg), contentAlignment = Alignment.Center) { content() }
    }
    @Composable override fun FilledTonalIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) {
        Box(modifier.size(PreviewDimens.controlLg), contentAlignment = Alignment.Center) { content() }
    }
    @Composable override fun OutlinedIconButton(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, colors: IconButtonColors?, border: BorderStroke?, interactionSource: MutableInteractionSource?, content: @Composable () -> Unit) {
        Box(modifier.size(PreviewDimens.controlLg), contentAlignment = Alignment.Center) { content() }
    }
    @Composable override fun ListItem(headlineContent: @Composable () -> Unit, modifier: Modifier, overlineContent: (@Composable () -> Unit)?, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, colors: ListItemColors?, tonalElevation: Dp, shadowElevation: Dp) {
        Row(modifier.fillMaxWidth()) {
            leadingContent?.invoke()
            Column(Modifier.weight(1f)) { overlineContent?.invoke(); headlineContent(); supportingContent?.invoke() }
            trailingContent?.invoke()
        }
    }
    @Composable override fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, offset: DpOffset, scrollState: ScrollState?, shape: Shape?, surfaceSlot: SurfaceSlot, hazeState: HazeState?, properties: PopupProperties?, content: @Composable ColumnScope.() -> Unit) {
        if (expanded) Column(modifier, content = content)
    }
    @Composable override fun DropdownMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier, leadingIcon: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, enabled: Boolean, colors: MenuItemColors?, contentPadding: PaddingValues, interactionSource: MutableInteractionSource?) {
        Row(modifier.padding(contentPadding)) { leadingIcon?.invoke(); text(); trailingIcon?.invoke() }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun ScrollableTabRow(selectedTabIndex: Int, modifier: Modifier, scrollState: ScrollState?, containerColor: Color, contentColor: Color, edgePadding: Dp, indicator: (@Composable TabIndicatorScope.() -> Unit)?, divider: (@Composable () -> Unit)?, tabs: @Composable () -> Unit) {
        Row(modifier) { tabs() }
    }
    @Composable override fun Tab(selected: Boolean, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape?, text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, selectedContentColor: Color, unselectedContentColor: Color, interactionSource: MutableInteractionSource?) {
        Row(modifier) { icon?.invoke(); text?.invoke() }
    }
    @Composable override fun OutlinedTextField(state: TextFieldState, modifier: Modifier, enabled: Boolean, readOnly: Boolean, textStyle: TextStyle?, label: (@Composable () -> Unit)?, placeholder: (@Composable () -> Unit)?, trailingIcon: (@Composable () -> Unit)?, supportingText: (@Composable () -> Unit)?, isError: Boolean, outputTransformation: OutputTransformation?, keyboardOptions: KeyboardOptions, lineLimits: TextFieldLineLimits, scrollState: ScrollState?, shape: Shape?, colors: TextFieldColors?) {
        Column(modifier) { label?.invoke(); Text(state.text.toString()); supportingText?.invoke() }
    }
    @Composable override fun ExposedDropdownField(label: String, valueKey: String, options: List<Pair<String, String>>, onValueChange: (String) -> Unit, modifier: Modifier, enabled: Boolean) {
        Text(text = options.firstOrNull { it.first == valueKey }?.second ?: valueKey, modifier = modifier)
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun DatePicker(state: DatePickerState, modifier: Modifier, colors: DatePickerColors?) { Box(modifier) }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TimePicker(state: TimePickerState, modifier: Modifier, colors: TimePickerColors?) { Box(modifier) }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun SwipeToDismissBox(state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier, enableDismissFromStartToEnd: Boolean, enableDismissFromEndToStart: Boolean, gesturesEnabled: Boolean, content: @Composable RowScope.() -> Unit) {
        Row(modifier, content = content)
    }
    @Composable override fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier, enabled: Boolean, colors: CheckboxColors?) { Box(modifier.size(PreviewDimens.controlXs)) }
    @Composable override fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean, colors: RadioButtonColors?) { Box(modifier.size(PreviewDimens.controlXs)) }
    @Composable override fun Divider(modifier: Modifier, thickness: Dp, color: Color) { Box(modifier.fillMaxWidth().height(PreviewDimens.dividerThickness)) }
    @Composable override fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier, enabled: Boolean, leadingIcon: (@Composable () -> Unit)?) {
        Row(modifier) { leadingIcon?.invoke(); label() }
    }
    @Composable override fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean, valueRange: ClosedFloatingPointRange<Float>, steps: Int, onValueChangeFinished: (() -> Unit)?) {
        Box(modifier.fillMaxWidth().height(PreviewDimens.controlSm))
    }
    @Composable override fun <T> SingleChoiceSegmented(options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier, fullWidth: Boolean, selectable: (T) -> Boolean, label: @Composable (T) -> String) {
        Row(modifier) { options.forEach { Text(label(it)) } }
    }
    @Composable override fun <T> MultiChoiceSegmented(options: List<T>, selected: Set<T>, onToggle: (T, Boolean) -> Unit, modifier: Modifier, label: @Composable (T) -> String) {
        Row(modifier) { options.forEach { Text(label(it)) } }
    }
    @Composable override fun LoadingIndicator(modifier: Modifier, size: Dp, strokeWidth: Dp, color: Color) { Box(modifier.size(size)) }
    @Composable override fun CircularProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, strokeWidth: Dp, trackColor: Color) { Box(modifier.size(PreviewDimens.iconLg)) }
    @Composable override fun LinearProgressIndicator(progress: (() -> Float)?, modifier: Modifier, color: Color, trackColor: Color) { Box(modifier.fillMaxWidth().height(PreviewDimens.spacingXs)) }
    @Composable override fun TextFieldFrame(modifier: Modifier, label: String?, labelStyle: TextStyle?, supportingText: String?, isError: Boolean, shape: Shape?, content: @Composable (Modifier, (@Composable () -> Unit)?, (@Composable () -> Unit)?) -> Unit) {
        Box(modifier) { content(Modifier, label?.let { { Text(it) } }, supportingText?.let { { Text(it) } }) }
    }
    @Composable override fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, title: (@Composable () -> Unit)?, text: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties) {
        Column(modifier) { icon?.invoke(); title?.invoke(); text?.invoke(); Row { dismissButton?.invoke(); confirmButton() } }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun ModalBottomSheet(onDismissRequest: () -> Unit, modifier: Modifier, sheetState: SheetState?, shape: Shape?, containerColor: Color?, dragHandle: (@Composable () -> Unit)?, contentWindowInsets: (@Composable () -> WindowInsets)?, properties: ModalBottomSheetProperties, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier) { dragHandle?.invoke(); content() }
    }
    @Composable override fun SheetDragHandle() { Box(Modifier.size(PreviewDimens.controlLg, PreviewDimens.spacingXs)) }
    @Composable override fun CardGroup(modifier: Modifier, title: (@Composable () -> Unit)?, titleAction: (@Composable () -> Unit)?, outerCorner: Dp?, content: CardGroupScope.() -> Unit) {
        val entries = mutableListOf<@Composable () -> Unit>()
        object : CardGroupScope {
            override fun item(onClick: (() -> Unit)?, onLongClick: (() -> Unit)?, modifier: Modifier, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, headlineContent: @Composable () -> Unit) {
                entries += { Row(modifier) { leadingContent?.invoke(); Column { headlineContent(); supportingContent?.invoke() }; trailingContent?.invoke() } }
            }
            override fun header(content: @Composable () -> Unit) { entries += content }
            override fun expandableItem(expanded: Boolean, onExpandedChange: (Boolean) -> Unit, modifier: Modifier, supportingContent: (@Composable () -> Unit)?, leadingContent: (@Composable () -> Unit)?, trailingContent: (@Composable () -> Unit)?, headlineContent: @Composable () -> Unit, expandedContent: @Composable () -> Unit) {
                entries += { Column(modifier) { headlineContent(); if (expanded) expandedContent() } }
            }
        }.apply(content)
        Column(modifier) {
            if (title != null || titleAction != null) Row { title?.invoke(); titleAction?.invoke() }
            entries.forEach { it() }
        }
    }
    @Composable override fun SegmentTabRow(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier, maxVisible: Int, position: State<Float>?, onPositionDrag: ((Float) -> Unit)?, onPositionDragEnd: ((Int) -> Unit)?, glassBackdrop: Backdrop?) {
        Row(modifier) { tabs.forEach { Text(it) } }
    }
    @Composable override fun ValuePill(text: String, modifier: Modifier) { Text(text = text, modifier = modifier) }
    @Composable override fun AccentIndicator(color: Color, modifier: Modifier) { Box(modifier.size(PreviewDimens.spacingS)) }
}

private object PreviewCompositeRenderer : MioCompositeRenderer {
    @Composable override fun SnackbarHost(state: AppSnackbarState, modifier: Modifier, placement: AppSnackbarPlacement) {
        state.current?.let { Text(text = it.notice.message, modifier = modifier) }
    }
    @Composable override fun CompactTextField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier, monospace: Boolean, onFocus: () -> Unit) {
        Text(text = value.ifEmpty { placeholder }, modifier = modifier)
    }
    @Composable override fun EntityCard(title: String, onClick: () -> Unit, modifier: Modifier, titleModifier: Modifier, subtitle: String?, badge: String?, iconType: BrandIconType?, iconImage: String?, iconModifier: Modifier, leading: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)?, onMore: (() -> Unit)?, moreContentDescription: String?, selected: Boolean, grouped: Boolean, isFirst: Boolean, isLast: Boolean, onLongClick: (() -> Unit)?, scrollableTitle: Boolean) {
        Row(modifier) { leading?.invoke(); Column { Text(title, modifier = titleModifier); subtitle?.let { Text(it) } }; trailing?.invoke() }
    }
    @Composable override fun EntityOptionRow(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, subtitle: String?, icon: EntityIconSpec?, subtitleMaxLines: Int) {
        Column(modifier) { Text(name); subtitle?.let { Text(it) } }
    }
    @Composable override fun EntitySelectCircle(selected: Boolean, unselectedIcon: ImageVector, contentDescription: String, onSelect: () -> Unit, modifier: Modifier, loading: Boolean, enabled: Boolean) {
        Box(modifier.size(PreviewDimens.avatarCompactSize))
    }
    @Composable override fun EntityIcon(name: String, modifier: Modifier, image: String?, type: BrandIconType?, style: EntityIconStyle, contentDescription: String?) {
        val sz = if (style.size != Dp.Unspecified) style.size else PreviewDimens.avatarCompactSize
        Box(modifier.size(sz), contentAlignment = Alignment.Center) { Text(name.take(1)) }
    }
    @Composable override fun SettingsEntryItem(icon: ImageVector, headline: String, supporting: String, modifier: Modifier) {
        Column(modifier) { Text(headline); Text(supporting) }
    }
    @Composable override fun ConfirmDialog(title: String, message: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit, confirmColor: Color) {
        Column { Text(title); Text(message); Text(confirmLabel) }
    }
    @Composable override fun TextInputDialog(title: String, value: String, onValueChange: (String) -> Unit, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, label: String?, placeholder: String?, confirmEnabled: Boolean, keyboardType: KeyboardType, isError: Boolean, supportingText: String?) {
        Column { Text(title); Text(value); Text(confirmLabel) }
    }
    @Composable override fun SingleOptionPickerDialog(title: String, options: List<OptionPickerItem>, selectedId: String?, onSelect: (String) -> Unit, onDismiss: () -> Unit, selectedIds: Set<String>?) {
        Column { Text(title); options.forEach { Text(it.label) } }
    }
    @Composable override fun WheelSheet(title: String, entries: List<String>, initialIndex: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
        Column { Text(title); entries.getOrNull(initialIndex)?.let { Text(it) } }
    }
    @Composable override fun EntityActionSheet(title: String, actions: List<SheetAction>, onDismiss: () -> Unit, avatarText: String?, avatarImage: String?, onAvatarClick: (() -> Unit)?) {
        Column { Text(title); actions.forEach { Text(it.label) } }
    }
    @Composable override fun SwipeDeleteCard(onDelete: () -> Unit, modifier: Modifier, secondaryAction: SwipeCardAction?, deleteContentDescription: String?, cancelContentDescription: String?, content: @Composable () -> Unit) {
        Box(modifier) { content() }
    }
    @Composable override fun AnchoredMenuPanel(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier, hazeState: HazeState?, fixedHeight: Boolean, content: @Composable ColumnScope.() -> Unit) {
        if (expanded) Column(modifier, content = content)
    }
    @Composable override fun AppPopover(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: Alignment?, offset: IntOffset, interceptOutsideTouch: Boolean, content: @Composable BoxScope.() -> Unit) {
        if (expanded) Box(modifier, content = content)
    }
    @Composable override fun MorphPopup(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier, alignment: MorphPopupAlignment, preferAbove: Boolean, hideAnchorWhileOpen: Boolean, cornerRadius: Dp, maxWidth: Dp, intrinsicWidth: Boolean, animateSizeChanges: Boolean, surfaceStyle: SurfaceStyle?, hazeState: HazeState?, anchorRectOverride: Rect?, anchor: @Composable () -> Unit, menuContent: @Composable ColumnScope.() -> Unit) {
        Column(modifier) { anchor(); if (expanded) menuContent() }
    }
    @Composable override fun Badge(text: String, modifier: Modifier, pill: Boolean, banner: Boolean, actionLabel: String?, onAction: (() -> Unit)?) {
        Text(text = text, modifier = modifier)
    }
    @Composable override fun CornerCountBadge(count: Int, modifier: Modifier, color: Color) {
        if (count > 0) Text(text = count.toString(), modifier = modifier)
    }
    @Composable override fun ShimmerBox(modifier: Modifier, shape: Shape?) { Box(modifier) }
    @Composable override fun EntityCardSkeletonList(modifier: Modifier, count: Int, grouped: Boolean, showSubtitle: Boolean, scrollable: Boolean, contentPadding: PaddingValues) {
        Box(modifier.padding(contentPadding))
    }
    @Composable override fun CardGroupSkeleton(modifier: Modifier, groups: Int, rowsPerGroup: Int) { Box(modifier) }
    @Composable override fun DetailSection(title: String, actionLabel: String?, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
        Column { Text(title); content() }
    }
    @Composable override fun InsetCapsule(modifier: Modifier, content: @Composable RowScope.() -> Unit) { Row(modifier, content = content) }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun DatePickerDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier, dismissButton: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier) { content(); Row { dismissButton?.invoke(); confirmButton() } }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TimePickerDialog(state: TimePickerState, onDismissRequest: () -> Unit, onConfirm: (Int, Int) -> Unit, modifier: Modifier, title: String?, confirmText: String?, dismissText: String?, shape: Shape?, properties: DialogProperties) {
        Column(modifier) { title?.let { Text(it) } }
    }
    @Composable override fun StyleTuningPanel(schema: StyleTuningSchema, values: Map<String, StyleTuningValue>, onValueChange: (String, StyleTuningValue) -> Unit, onReset: () -> Unit, modifier: Modifier, title: String) {
        if (!schema.isEmpty()) Text(text = title, modifier = modifier)
    }
}

private object PreviewPageChromeRenderer : MioPageChromeRenderer {
    @Composable override fun SettingsPage(title: String, onBack: () -> Unit, bottomBar: (@Composable () -> Unit)?, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, content: @Composable ColumnScope.() -> Unit) {
        Column { Row { Text(title); topBarActions() }; content(); bottomBar?.invoke() }
    }
    @Composable override fun SettingsTabsPage(title: String, onBack: () -> Unit, tabs: List<String>?, selectedTab: Int, onTabSelect: (Int) -> Unit, topBarActions: @Composable RowScope.() -> Unit, bottomBarLeading: (@Composable () -> Unit)?, bottomBarTrailing: (@Composable () -> Unit)?, maxVisibleTabs: Int, contentSwipeEnabled: Boolean, content: @Composable ColumnScope.(Int) -> Unit) {
        Column { Row { Text(title); topBarActions() }; content(selectedTab) }
    }
    @Composable override fun TopLevelPage(title: String, bottomOverlayInset: Dp, modifier: Modifier, topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean, applyHorizontalPadding: Boolean, content: @Composable ColumnScope.(Dp, Dp) -> Unit) {
        Column(modifier) { Row { Text(title); topBarActions() }; content(0.dp, bottomOverlayInset) }
    }
    @Composable override fun HomeBottomBar(tabs: List<MioHomeNavTabItem>, selectedTabIndex: Int, centerAction: MioHomeNavCenterAction, pagerPosition: (() -> Float)?, glassBackdrop: Backdrop?, modifier: Modifier, defaultContent: @Composable () -> Unit) {
        Box(modifier) { defaultContent() }
    }
    @Composable override fun floatingNavChromeModifier(shape: Shape, glassBackdrop: Backdrop?): Modifier = Modifier
    @Composable override fun Scaffold(modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit, snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit, floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color, contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit) {
        Column(modifier) { topBar(); Box(Modifier.weight(1f)) { content(PaddingValues(0.dp)) }; bottomBar(); snackbarHost(); floatingActionButton() }
    }
    @Composable override fun ModalNavigationDrawer(drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?, gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit) {
        Box(modifier) { content() }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable override fun TopAppBar(title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?, colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?) {
        Row(modifier) { navigationIcon(); title(); actions() }
    }
}

private object PreviewChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = PreviewDimens.topBarHeight
    @Composable override fun TopBar(topInsetHeight: Dp, hazeState: HazeState?, modifier: Modifier, leadingSlot: @Composable RowScope.() -> Unit, titleSlot: @Composable RowScope.() -> Unit, trailingSlot: @Composable RowScope.() -> Unit) {
        Row(modifier) { leadingSlot(); titleSlot(); trailingSlot() }
    }
    @Composable override fun MessageFrame(isUser: Boolean, openTop: Boolean, openBottom: Boolean, isSliced: Boolean, surfaceVisible: Boolean, hazeState: HazeState?, shape: Shape, modifier: Modifier, content: @Composable () -> Unit) {
        Box(modifier) { content() }
    }
    @Composable override fun ComposerChrome(hazeState: HazeState?, hasFocusedInput: Boolean, imeProgress: Float, modifier: Modifier, attachmentsSlot: @Composable () -> Unit, inputSlot: @Composable () -> Unit, bottomRowSlot: @Composable () -> Unit) {
        Column(modifier) { attachmentsSlot(); inputSlot(); bottomRowSlot() }
    }
    @Composable override fun DrawerChrome(modifier: Modifier, roundedEnd: Boolean, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier, content = content)
    }
    @Composable override fun TurnProcessPill(label: String, running: Boolean, expanded: Boolean, onClick: () -> Unit, modifier: Modifier, failed: Boolean, hazeState: HazeState?, leadingIcon: ImageVector?) {
        Text(text = label, modifier = modifier)
    }
}

/**
 * Debug 变体专属 IDE `@Preview` 最小预览夹具实现（Release 变体物理 0 字节剔除）。
 * 严禁在 `LocalInspectionMode.current == false` 的真实运行期调用。
 */
internal object DebugIdePreviewFixtureImpl {
    private val previewLightExtend = ExtendColors(
        red1 = Color(0xFFFFECE8), red2 = Color(0xFFFDCDC5), red3 = Color(0xFFFBACA3), red4 = Color(0xFFF98981), red5 = Color(0xFFF76560),
        red6 = Color(0xFFF53F3F), red7 = Color(0xFFCB272D), red8 = Color(0xFFA1151E), red9 = Color(0xFF770813), red10 = Color(0xFF4D000A),
        orange1 = Color(0xFFFFF7E8), orange2 = Color(0xFFFFE4BA), orange3 = Color(0xFFFFCF8B), orange4 = Color(0xFFFFB65D), orange5 = Color(0xFFFF9A2E),
        orange6 = Color(0xFFFF7D00), orange7 = Color(0xFFD25F00), orange8 = Color(0xFFA64500), orange9 = Color(0xFF792E00), orange10 = Color(0xFF4D1B00),
        green1 = Color(0xFFE8FFEA), green2 = Color(0xFFAFF0B5), green3 = Color(0xFF7BE188), green4 = Color(0xFF4CD263), green5 = Color(0xFF23C343),
        green6 = Color(0xFF00B42A), green7 = Color(0xFF009A29), green8 = Color(0xFF008026), green9 = Color(0xFF006622), green10 = Color(0xFF004D1C),
        blue1 = Color(0xFFE8F7FF), blue2 = Color(0xFFC3E7FE), blue3 = Color(0xFF9FD4FD), blue4 = Color(0xFF7BC0FC), blue5 = Color(0xFF57A9FB),
        blue6 = Color(0xFF3491FA), blue7 = Color(0xFF206CCF), blue8 = Color(0xFF114BA3), blue9 = Color(0xFF063078), blue10 = Color(0xFF001A4D),
        gray1 = Color(0xFFF7F8FA), gray2 = Color(0xFFF2F3F5), gray3 = Color(0xFFE5E6EB), gray4 = Color(0xFFC9CDD4), gray5 = Color(0xFFA9AEB8),
        gray6 = Color(0xFF86909C), gray7 = Color(0xFF6B7785), gray8 = Color(0xFF4E5969), gray9 = Color(0xFF272E3B), gray10 = Color(0xFF1D2129),
        onScrim = Color.White, meshBase = Color(0xFFF5E6FF), meshBlob1 = Color(0xFFD4A5FF), meshBlob2 = Color(0xFFA5D6FF), meshBlob3 = Color(0xFFFFC8A5),
        pillGlowBlue = Color(0xFF4285F4), pillGlowRed = Color(0xFFEA4335), pillGlowYellow = Color(0xFFFBBC05), pillGlowGreen = Color(0xFF34A853),
        comfyModel = Color(0xFFA492CF), comfyClip = Color(0xFFC8A442), comfyVae = Color(0xFFCA796B), comfyConditioning = Color(0xFFD28E59),
        comfyLatent = Color(0xFFBC81AA), comfyImage = Color(0xFF6CA4CF), comfyMask = Color(0xFF78AF88), comfyVideo = Color(0xFF5EAFAC), comfyFallback = Color(0xFF919CAC),
    )

    private val previewDarkExtend = ExtendColors(
        red1 = Color(0xFF4D000A), red2 = Color(0xFF770611), red3 = Color(0xFFA1161F), red4 = Color(0xFFCB2E34), red5 = Color(0xFFF54E4E),
        red6 = Color(0xFFF76965), red7 = Color(0xFFF98D86), red8 = Color(0xFFFBB0A7), red9 = Color(0xFFFDD1CA), red10 = Color(0xFFFFF0EC),
        orange1 = Color(0xFF4D1B00), orange2 = Color(0xFF793004), orange3 = Color(0xFFA64B0A), orange4 = Color(0xFFD26913), orange5 = Color(0xFFFF8D1F),
        orange6 = Color(0xFFFF9626), orange7 = Color(0xFFFFB357), orange8 = Color(0xFFFFCD87), orange9 = Color(0xFFFFE3B8), orange10 = Color(0xFFFFF7E8),
        green1 = Color(0xFF004D1C), green2 = Color(0xFF046625), green3 = Color(0xFF0A802D), green4 = Color(0xFF129A37), green5 = Color(0xFF1DB440),
        green6 = Color(0xFF27C346), green7 = Color(0xFF50D266), green8 = Color(0xFF7EE18B), green9 = Color(0xFFB2F0B7), green10 = Color(0xFFEBFFEC),
        blue1 = Color(0xFF001A4D), blue2 = Color(0xFF052F78), blue3 = Color(0xFF134CA3), blue4 = Color(0xFF2971CF), blue5 = Color(0xFF469AFA),
        blue6 = Color(0xFF5AAAFB), blue7 = Color(0xFF7DC1FC), blue8 = Color(0xFFA1D5FD), blue9 = Color(0xFFC6E8FE), blue10 = Color(0xFFEAF8FF),
        gray1 = Color(0xFF17171A), gray2 = Color(0xFF2E2E30), gray3 = Color(0xFF484849), gray4 = Color(0xFF5F5F60), gray5 = Color(0xFF78787A),
        gray6 = Color(0xFF929293), gray7 = Color(0xFFABABAC), gray8 = Color(0xFFC5C5C5), gray9 = Color(0xFFDFDFDF), gray10 = Color(0xFFF6F6F6),
        onScrim = Color.White, meshBase = Color(0xFF1A0A2E), meshBlob1 = Color(0xFF4A1A7A), meshBlob2 = Color(0xFF1A3A6A), meshBlob3 = Color(0xFF6A2A1A),
        pillGlowBlue = Color(0xFF4285F4), pillGlowRed = Color(0xFFEA4335), pillGlowYellow = Color(0xFFFBBC05), pillGlowGreen = Color(0xFF34A853),
        comfyModel = Color(0xFFA492CF), comfyClip = Color(0xFFC8A442), comfyVae = Color(0xFFCA796B), comfyConditioning = Color(0xFFD28E59),
        comfyLatent = Color(0xFFBC81AA), comfyImage = Color(0xFF6CA4CF), comfyMask = Color(0xFF78AF88), comfyVideo = Color(0xFF5EAFAC), comfyFallback = Color(0xFF919CAC),
    )

    private fun previewCodeHighlight(isDark: Boolean, bodyText: Color): CodeHighlightColors = if (isDark) {
        CodeHighlightColors(
            keyword = Color(0xFFC678DD), string = Color(0xFF98C379), number = Color(0xFFD19A66), comment = Color(0xFF5C6370),
            function = Color(0xFF61AFEF), operator = Color(0xFF56B6C2), punctuation = Color(0xFFABB2BF), className = Color(0xFFE5C07B),
            property = Color(0xFFE06C75), boolean = Color(0xFFD19A66), variable = Color(0xFFE06C75), tag = Color(0xFFE06C75),
            attrName = Color(0xFFD19A66), attrValue = Color(0xFF98C379), fallback = bodyText,
        )
    } else {
        CodeHighlightColors(
            keyword = Color(0xFFA626A4), string = Color(0xFF50A14F), number = Color(0xFFC18401), comment = Color(0xFF9CA0A4),
            function = Color(0xFF4078F2), operator = Color(0xFF0184BC), punctuation = Color(0xFF383A42), className = Color(0xFFC18401),
            property = Color(0xFFE45649), boolean = Color(0xFFC18401), variable = Color(0xFFE45649), tag = Color(0xFFE45649),
            attrName = Color(0xFFC18401), attrValue = Color(0xFF50A14F), fallback = bodyText,
        )
    }

    private val previewSurfacePack: SurfaceSpecPack = SurfaceSpecPack(
        SurfaceSlot.entries.associateWith { slot ->
            val schemeSlot = when (slot) {
                SurfaceSlot.UserBubble, SurfaceSlot.CardSelected -> SchemeColorSlot.PrimaryContainer
                SurfaceSlot.Card, SurfaceSlot.ControlRaised -> SchemeColorSlot.SurfaceBright
                SurfaceSlot.DialogSurface, SurfaceSlot.AssistantBubble -> SchemeColorSlot.SurfaceContainerHigh
                SurfaceSlot.Badge -> SchemeColorSlot.SecondaryContainer
                else -> SchemeColorSlot.SurfaceContainer
            }
            SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(schemeSlot)))
        },
    )

    private val previewSemantics = CompiledSurfaceSemantics(
        supportsGlass = false, usesChromaticNavLens = false, staticBackdropBlurDp = 0f,
        pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
        cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
        dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
        dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
        etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
        fieldContainerColor = ColorSpec.Absolute(0x00000000L),
        fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.Outline),
        fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
        fieldReadOnlyBorderColor = ColorSpec.WithAlpha(ColorSpec.Scheme(SchemeColorSlot.Outline), PreviewReadOnlyBorderAlpha),
        userBubbleNeutralOnSurface = false,
    )

    private val previewTokens: StylePackTokens = StylePackTokens(
        shapes = StyleShapeTokens.fromGeometry(
            xsCorner = PreviewDimens.radiusXs, smallCorner = PreviewDimens.smallCorner,
            mediumCorner = PreviewDimens.mediumCorner, largeCorner = PreviewDimens.largeCorner,
            groupOuterCorner = PreviewDimens.groupOuterCorner, groupInnerCorner = PreviewDimens.groupInnerCorner,
            groupItemSpacing = PreviewDimens.groupItemSpacing, bubbleTailCorner = PreviewDimens.bubbleTailCorner,
            cornerCurve = CornerCurve.Circular,
        ),
        spacing = MioStyleSpacing(
            xxs = PreviewDimens.spacingXxs, xs = PreviewDimens.spacingXs, sm = PreviewDimens.spacingSm,
            s = PreviewDimens.spacingS, compact = PreviewDimens.spacingCompact, m = PreviewDimens.spacingM,
            l = PreviewDimens.spacingL, xl = PreviewDimens.spacingXl, xxl = PreviewDimens.spacingXxl,
            pageSideInset = PreviewDimens.pageSideInset, pageBottomInset = PreviewDimens.pageBottomInset,
        ),
        icons = MioStyleIcons(
            xs = PreviewDimens.iconXs, sm = PreviewDimens.iconSm, smMd = PreviewDimens.iconSmMd,
            md = PreviewDimens.iconMd, lg = PreviewDimens.iconLg,
        ),
        controls = MioStyleControls(
            heightXs = PreviewDimens.controlXs, heightSm = PreviewDimens.controlSm,
            heightMd = PreviewDimens.controlMd, heightLg = PreviewDimens.controlLg,
            createToolbarHeight = PreviewDimens.createToolbarHeight,
            dialogMaxWidthSm = PreviewDimens.dialogMaxWidthSm, dialogMaxWidthMd = PreviewDimens.dialogMaxWidthMd,
            dialogMaxWidthLg = PreviewDimens.dialogMaxWidthLg, popoverMaxHeight = PreviewDimens.popoverMaxHeight,
        ),
        borders = MioStyleBorders(hairline = PreviewDimens.borderHairline, strong = PreviewDimens.borderStrong),
        baselines = StyleBaselines(
            touchTargetMin = PreviewDimens.touchTargetMin, dialogMinWidth = PreviewDimens.dialogMinWidth,
            pageSideInset = PreviewDimens.pageSideInset, pageBottomInset = PreviewDimens.pageBottomInset,
            anchorGap = PreviewDimens.anchorGap, viewportEdgeGap = PreviewDimens.viewportEdgeGap,
            fabClearance = PreviewDimens.fabClearance, bottomNavClearance = PreviewDimens.bottomNavClearance,
            segmentTabClearance = PreviewDimens.segmentTabClearance,
            avatarSize = PreviewDimens.avatarSize, avatarCompactSize = PreviewDimens.avatarCompactSize,
        ),
        typography = StyleTypographyTokens(FontFamily.SansSerif, JetBrainsMono, useExpressiveTypography = false),
        motion = StyleMotionTokens(MotionParadigm.Smooth, PressFeedback.Scale(), DefaultColorTransitionMs, StyleNavTransitions.Standard),
    )

    private fun previewFlow(isDark: Boolean): BaseFlowColors = if (isDark) {
        BaseFlowColors(Color(0xFF60A5FA), Color(0xFFFBBF24), Color(0xFFB794F6), Color(0xFF2DD4BF), Color(0xFF60A5FA))
    } else {
        BaseFlowColors(Color(0xFF2563EB), Color(0xFFD97706), Color(0xFF7C5CBF), Color(0xFF0F766E), Color(0xFF2563EB))
    }

    private val previewStandardInkSlots = InkPackSlotMap(
        heading = InkPackSlotSpec.Solid(InkTone.Primary), metric = InkPackSlotSpec.Solid(InkTone.Primary),
        assistant = InkPackSlotSpec.Solid(InkTone.Primary), thinking = InkPackSlotSpec.Solid(InkTone.Muted),
    )

    private val previewStandardInk = InkPackDefinition(
        id = InkPackId.STANDARD, label = "主题纯色", scriptName = "Standard",
        stops = emptyList(), starAccent = null, backdrop = null,
        light = previewStandardInkSlots, dark = previewStandardInkSlots,
    )

    val previewPack: StylePack = StylePack(
        id = "ide_preview_fixture",
        label = "IDE Preview",
        description = "Android Studio Preview-only neutral fixture (Debug only)",
        colorPolicy = ColorPolicy.Full,
        capabilities = setOf(StyleCapability.Wallpaper, StyleCapability.InkPack),
        tuningSchema = StyleTuningSchema(
            listOf(
                standardMessageBubbleParam(), standardAvatarSurgeParam(),
                standardMessageAnimationParam(), standardScrollBounceParam(),
            ),
        ),
        tokens = previewTokens,
        chromeBlurTarget = ChromeBlurTarget.None,
        resolveColors = { baseInput, _ ->
            val resolvedText = baseInput.textColors
            ResolvedStyleColors(
                colorScheme = baseInput.scheme, textColors = resolvedText, extendColors = baseInput.extendColors,
                codeHighlightColors = baseInput.codeHighlightColors, flow = baseInput.flow,
                ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
                namedColors = emptyMap(),
            )
        },
        surfaceCompiler = { _, _, _, _ -> CompiledSurfacePack(previewSurfacePack, previewSurfacePack, previewSemantics) },
        previewCard = { _ -> },
        iconPack = PreviewIconPack,
        controlRenderer = PreviewControlRenderer,
        compositeRenderer = PreviewCompositeRenderer,
        chromeRenderer = PreviewPageChromeRenderer,
        chatStageRenderer = PreviewChatStageRenderer,
        isDebugOnly = true,
    )

    fun buildBaseColorInput(isDark: Boolean): BaseColorInput {
        val scheme = if (isDark) darkColorScheme() else lightColorScheme()
        val extend = if (isDark) previewDarkExtend else previewLightExtend
        return BaseColorInput(
            scheme = scheme, textColors = textColors(scheme, extend), extendColors = extend,
            codeHighlightColors = previewCodeHighlight(isDark, scheme.onSurface),
            flow = previewFlow(isDark), ink = previewStandardInk, isDark = isDark,
        )
    }
}

internal object IdePreviewStyleFixture {
    fun resolveBaseColorInput(isDark: Boolean, inspectionMode: Boolean): BaseColorInput {
        check(inspectionMode) {
            "IdePreviewStyleFixture is strictly restricted to LocalInspectionMode == true"
        }
        return DebugIdePreviewFixtureImpl.buildBaseColorInput(isDark)
    }

    fun previewStylePack(inspectionMode: Boolean): StylePack {
        check(inspectionMode) {
            "IdePreviewStyleFixture is strictly restricted to LocalInspectionMode == true"
        }
        return DebugIdePreviewFixtureImpl.previewPack
    }
}
