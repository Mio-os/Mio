package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.HazeState

/**
 * 新粗野主义独立原生复合组件渲染器（26 / 26 直实 [MioCompositeRenderer]，零默认回落）。
 */
@Immutable
internal object DevBrutalistCompositeRenderer : MioCompositeRenderer {
    @Composable
    override fun SnackbarHost(
        state: AppSnackbarState,
        modifier: Modifier,
        placement: AppSnackbarPlacement,
    ) = DevBrutalistSnackbarHostImpl(state, modifier, placement)

    @Composable
    override fun CompactTextField(
        value: String,
        onValueChange: (String) -> Unit,
        placeholder: String,
        modifier: Modifier,
        monospace: Boolean,
        onFocus: () -> Unit,
    ) = DevBrutalistCompactTextFieldImpl(value, onValueChange, placeholder, modifier, monospace, onFocus)

    @Composable
    override fun EntityCard(
        title: String,
        onClick: () -> Unit,
        modifier: Modifier,
        titleModifier: Modifier,
        subtitle: String?,
        badge: String?,
        iconType: BrandIconType?,
        iconImage: String?,
        iconModifier: Modifier,
        leading: (@Composable () -> Unit)?,
        trailing: (@Composable () -> Unit)?,
        onMore: (() -> Unit)?,
        moreContentDescription: String?,
        selected: Boolean,
        grouped: Boolean,
        isFirst: Boolean,
        isLast: Boolean,
        onLongClick: (() -> Unit)?,
        scrollableTitle: Boolean,
    ) = DevBrutalistEntityCardImpl(
        title, onClick, modifier, titleModifier, subtitle, badge, iconType, iconImage, iconModifier,
        leading, trailing, onMore, moreContentDescription, selected, grouped, isFirst, isLast, onLongClick, scrollableTitle,
    )

    @Composable
    override fun EntityOptionRow(
        name: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        subtitle: String?,
        icon: EntityIconSpec?,
        subtitleMaxLines: Int,
    ) = DevBrutalistEntityOptionRowImpl(name, selected, onClick, modifier, subtitle, icon, subtitleMaxLines)

    @Composable
    override fun EntitySelectCircle(
        selected: Boolean,
        unselectedIcon: ImageVector,
        contentDescription: String,
        onSelect: () -> Unit,
        modifier: Modifier,
        loading: Boolean,
        enabled: Boolean,
    ) = DevBrutalistEntitySelectCircleImpl(selected, unselectedIcon, contentDescription, onSelect, modifier, loading, enabled)

    @Composable
    override fun EntityIcon(
        name: String,
        modifier: Modifier,
        image: String?,
        type: BrandIconType?,
        style: EntityIconStyle,
        contentDescription: String?,
    ) = DevBrutalistEntityIconImpl(name, modifier, image, type, style, contentDescription)

    @Composable
    override fun SettingsEntryItem(
        icon: ImageVector,
        headline: String,
        supporting: String,
        modifier: Modifier,
    ) = DevBrutalistSettingsEntryItemImpl(icon, headline, supporting, modifier)

    @Composable
    override fun ConfirmDialog(
        title: String,
        message: String,
        confirmLabel: String,
        onDismiss: () -> Unit,
        onConfirm: () -> Unit,
        confirmColor: Color,
    ) = DevBrutalistConfirmDialogImpl(title, message, confirmLabel, onDismiss, onConfirm, confirmColor)

    @Composable
    override fun TextInputDialog(
        title: String,
        value: String,
        onValueChange: (String) -> Unit,
        confirmLabel: String,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
        label: String?,
        placeholder: String?,
        confirmEnabled: Boolean,
        keyboardType: KeyboardType,
        isError: Boolean,
        supportingText: String?,
    ) = DevBrutalistTextInputDialogImpl(
        title, value, onValueChange, confirmLabel, onConfirm, onDismiss,
        label, placeholder, confirmEnabled, keyboardType, isError, supportingText,
    )

    @Composable
    override fun SingleOptionPickerDialog(
        title: String,
        options: List<OptionPickerItem>,
        selectedId: String?,
        onSelect: (String) -> Unit,
        onDismiss: () -> Unit,
        selectedIds: Set<String>?,
    ) = DevBrutalistSingleOptionPickerDialogImpl(title, options, selectedId, onSelect, onDismiss, selectedIds)

    @Composable
    override fun WheelSheet(
        title: String,
        entries: List<String>,
        initialIndex: Int,
        onConfirm: (Int) -> Unit,
        onDismiss: () -> Unit,
    ) = DevBrutalistWheelSheetImpl(title, entries, initialIndex, onConfirm, onDismiss)

    @Composable
    override fun EntityActionSheet(
        title: String,
        actions: List<SheetAction>,
        onDismiss: () -> Unit,
        avatarText: String?,
        avatarImage: String?,
        onAvatarClick: (() -> Unit)?,
    ) = DevBrutalistEntityActionSheetImpl(title, actions, onDismiss, avatarText, avatarImage, onAvatarClick)

    @Composable
    override fun SwipeDeleteCard(
        onDelete: () -> Unit,
        modifier: Modifier,
        secondaryAction: SwipeCardAction?,
        deleteContentDescription: String?,
        cancelContentDescription: String?,
        content: @Composable () -> Unit,
    ) = DevBrutalistSwipeDeleteCardImpl(onDelete, modifier, secondaryAction, deleteContentDescription, cancelContentDescription, content)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun AnchoredMenuPanel(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        hazeState: HazeState?,
        fixedHeight: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        if (!LocalNavForeground.current) return
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        val positionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
            dropdownMenuAnchorPosition = DevBrutalistCenteredMenuPosition,
        )
        val menuWidth = rememberDevBrutalistAnchoredMenuWidth()
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            popupPositionProvider = positionProvider,
            properties = PopupProperties(
                focusable = false,
                dismissOnClickOutside = false,
                dismissOnBackPress = false,
            ),
        ) {
            DevBrutalistAnchoredMenuBody(
                modifier = modifier,
                surfaceStyle = surfaceStyle,
                fixedHeight = fixedHeight,
                menuWidth = menuWidth,
                content = content,
            )
        }
    }

    @Composable
    override fun AppPopover(
        expanded: Boolean,
        onDismiss: () -> Unit,
        modifier: Modifier,
        alignment: Alignment?,
        offset: IntOffset,
        interceptOutsideTouch: Boolean,
        content: @Composable BoxScope.() -> Unit,
    ) = DevBrutalistAppPopoverImpl(expanded, onDismiss, modifier, alignment, offset, interceptOutsideTouch, content)

    @Composable
    override fun MorphPopup(
        expanded: Boolean,
        onDismiss: () -> Unit,
        modifier: Modifier,
        alignment: MorphPopupAlignment,
        preferAbove: Boolean,
        hideAnchorWhileOpen: Boolean,
        cornerRadius: Dp,
        maxWidth: Dp,
        intrinsicWidth: Boolean,
        animateSizeChanges: Boolean,
        surfaceStyle: SurfaceStyle?,
        hazeState: HazeState?,
        anchorRectOverride: Rect?,
        anchor: @Composable () -> Unit,
        menuContent: @Composable ColumnScope.() -> Unit,
    ) = DevBrutalistMorphPopupImpl(
        expanded, onDismiss, modifier, alignment, preferAbove, hideAnchorWhileOpen,
        cornerRadius, maxWidth, intrinsicWidth, animateSizeChanges, surfaceStyle,
        anchorRectOverride, anchor, menuContent,
    )

    @Composable
    override fun Badge(
        text: String,
        modifier: Modifier,
        pill: Boolean,
        banner: Boolean,
        actionLabel: String?,
        onAction: (() -> Unit)?,
    ) = DevBrutalistBadgeImpl(text, modifier, pill, banner, actionLabel, onAction)

    @Composable
    override fun CornerCountBadge(count: Int, modifier: Modifier, color: Color) =
        DevBrutalistCornerCountBadgeImpl(count, modifier, color)

    @Composable
    override fun ShimmerBox(modifier: Modifier, shape: Shape?) = DevBrutalistShimmerBoxImpl(modifier)

    @Composable
    override fun EntityCardSkeletonList(
        modifier: Modifier,
        count: Int,
        grouped: Boolean,
        showSubtitle: Boolean,
        scrollable: Boolean,
        contentPadding: PaddingValues,
    ) = DevBrutalistEntityCardSkeletonListImpl(modifier, count, grouped, showSubtitle, scrollable, contentPadding)

    @Composable
    override fun CardGroupSkeleton(modifier: Modifier, groups: Int, rowsPerGroup: Int) =
        DevBrutalistCardGroupSkeletonImpl(modifier, groups, rowsPerGroup)

    @Composable
    override fun DetailSection(
        title: String,
        actionLabel: String?,
        onAction: () -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevBrutalistDetailSectionImpl(title, actionLabel, onAction, content)

    @Composable
    override fun InsetCapsule(modifier: Modifier, content: @Composable RowScope.() -> Unit) =
        DevBrutalistInsetCapsuleImpl(modifier, content)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun DatePickerDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier,
        dismissButton: (@Composable () -> Unit)?,
        shape: Shape?,
        properties: DialogProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevBrutalistDatePickerDialogImpl(onDismissRequest, confirmButton, modifier, dismissButton, properties, content)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TimePickerDialog(
        state: TimePickerState,
        onDismissRequest: () -> Unit,
        onConfirm: (hour: Int, minute: Int) -> Unit,
        modifier: Modifier,
        title: String?,
        confirmText: String?,
        dismissText: String?,
        shape: Shape?,
        properties: DialogProperties,
    ) = DevBrutalistTimePickerDialogImpl(state, onDismissRequest, onConfirm, modifier, title, confirmText, dismissText, properties)

    @Composable
    override fun StyleTuningPanel(
        schema: StyleTuningSchema,
        values: Map<String, StyleTuningValue>,
        onValueChange: (key: String, value: StyleTuningValue) -> Unit,
        onReset: () -> Unit,
        modifier: Modifier,
        title: String,
    ) = DevBrutalistStyleTuningPanelImpl(schema, values, onValueChange, onReset, modifier, title)
}
