package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.HazeState

/**
 * System composite component rendering socket owned by [StylePack].
 * Strictly pure abstract `@Composable fun ...(): Unit` slots — zero properties,
 * zero non-Unit query hooks, and zero `@Composable` default interface bodies (Compose K2 rule).
 */
@Immutable
interface MioCompositeRenderer {
    @Composable
    fun SnackbarHost(
        state: AppSnackbarState,
        modifier: Modifier = Modifier,
        placement: AppSnackbarPlacement = AppSnackbarPlacement.Top,
    )

    @Composable
    fun CompactTextField(
        value: String,
        onValueChange: (String) -> Unit,
        placeholder: String,
        modifier: Modifier = Modifier,
        monospace: Boolean = false,
        onFocus: () -> Unit = {},
    )

    @Composable
    fun EntityCard(
        title: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        titleModifier: Modifier = Modifier,
        subtitle: String? = null,
        badge: String? = null,
        iconType: BrandIconType? = null,
        iconImage: String? = null,
        iconModifier: Modifier = Modifier,
        leading: (@Composable () -> Unit)? = null,
        trailing: (@Composable () -> Unit)? = null,
        onMore: (() -> Unit)? = null,
        moreContentDescription: String? = null,
        selected: Boolean = false,
        grouped: Boolean = false,
        isFirst: Boolean = true,
        isLast: Boolean = true,
        onLongClick: (() -> Unit)? = null,
        scrollableTitle: Boolean = false,
    )

    @Composable
    fun EntityOptionRow(
        name: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        subtitle: String? = null,
        icon: EntityIconSpec? = null,
        subtitleMaxLines: Int = 1,
    )

    @Composable
    fun EntitySelectCircle(
        selected: Boolean,
        unselectedIcon: ImageVector,
        contentDescription: String,
        onSelect: () -> Unit,
        modifier: Modifier = Modifier,
        loading: Boolean = false,
        enabled: Boolean = true,
    )

    @Composable
    fun EntityIcon(
        name: String,
        modifier: Modifier = Modifier,
        image: String? = null,
        type: BrandIconType? = null,
        style: EntityIconStyle = EntityIconStyle(),
        contentDescription: String? = null,
    )

    @Composable
    fun SettingsEntryItem(
        icon: ImageVector,
        headline: String,
        supporting: String,
        modifier: Modifier = Modifier,
    )

    @Composable
    fun ConfirmDialog(
        title: String,
        message: String,
        confirmLabel: String,
        onDismiss: () -> Unit,
        onConfirm: () -> Unit,
        confirmColor: Color = Color.Unspecified,
    )

    @Composable
    fun TextInputDialog(
        title: String,
        value: String,
        onValueChange: (String) -> Unit,
        confirmLabel: String,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
        label: String? = null,
        placeholder: String? = null,
        confirmEnabled: Boolean = true,
        keyboardType: KeyboardType = KeyboardType.Text,
        isError: Boolean = false,
        supportingText: String? = null,
    )

    @Composable
    fun SingleOptionPickerDialog(
        title: String,
        options: List<OptionPickerItem>,
        selectedId: String?,
        onSelect: (String) -> Unit,
        onDismiss: () -> Unit,
        selectedIds: Set<String>? = null,
    )

    @Composable
    fun WheelSheet(
        title: String,
        entries: List<String>,
        initialIndex: Int,
        onConfirm: (Int) -> Unit,
        onDismiss: () -> Unit,
    )

    @Composable
    fun EntityActionSheet(
        title: String,
        actions: List<SheetAction>,
        onDismiss: () -> Unit,
        avatarText: String? = null,
        avatarImage: String? = null,
        onAvatarClick: (() -> Unit)? = null,
    )

    @Composable
    fun SwipeDeleteCard(
        onDelete: () -> Unit,
        modifier: Modifier = Modifier,
        secondaryAction: SwipeCardAction? = null,
        deleteContentDescription: String? = null,
        cancelContentDescription: String? = null,
        content: @Composable () -> Unit,
    )

    @Composable
    fun AnchoredMenuPanel(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        hazeState: HazeState? = null,
        fixedHeight: Boolean = false,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun AppPopover(
        expanded: Boolean,
        onDismiss: () -> Unit,
        modifier: Modifier = Modifier,
        alignment: Alignment? = null,
        offset: IntOffset = IntOffset.Zero,
        interceptOutsideTouch: Boolean = true,
        content: @Composable BoxScope.() -> Unit,
    )

    @Composable
    fun MorphPopup(
        expanded: Boolean,
        onDismiss: () -> Unit,
        modifier: Modifier = Modifier,
        alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
        preferAbove: Boolean = false,
        hideAnchorWhileOpen: Boolean = true,
        cornerRadius: Dp = Dp.Unspecified,
        maxWidth: Dp = Dp.Unspecified,
        intrinsicWidth: Boolean = true,
        animateSizeChanges: Boolean = false,
        surfaceStyle: SurfaceStyle? = null,
        hazeState: HazeState? = null,
        anchorRectOverride: Rect? = null,
        anchor: @Composable () -> Unit,
        menuContent: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun Badge(
        text: String,
        modifier: Modifier = Modifier,
        pill: Boolean = false,
        banner: Boolean = false,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    )

    @Composable
    fun CornerCountBadge(
        count: Int,
        modifier: Modifier = Modifier,
        color: Color = Color.Unspecified,
    )

    @Composable
    fun ShimmerBox(
        modifier: Modifier = Modifier,
        shape: Shape? = null,
    )

    @Composable
    fun EntityCardSkeletonList(
        modifier: Modifier = Modifier,
        count: Int = 4,
        grouped: Boolean = false,
        showSubtitle: Boolean = true,
        scrollable: Boolean = false,
        contentPadding: PaddingValues = PaddingValues(0.dp),
    )

    @Composable
    fun CardGroupSkeleton(
        modifier: Modifier = Modifier,
        groups: Int = 2,
        rowsPerGroup: Int = 3,
    )

    @Composable
    fun DetailSection(
        title: String,
        actionLabel: String? = null,
        onAction: () -> Unit = {},
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun InsetCapsule(
        modifier: Modifier = Modifier,
        content: @Composable RowScope.() -> Unit,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun DatePickerDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        dismissButton: (@Composable () -> Unit)? = null,
        shape: Shape? = null,
        properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        content: @Composable ColumnScope.() -> Unit,
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun TimePickerDialog(
        state: TimePickerState,
        onDismissRequest: () -> Unit,
        onConfirm: (hour: Int, minute: Int) -> Unit,
        modifier: Modifier = Modifier,
        title: String? = null,
        confirmText: String? = null,
        dismissText: String? = null,
        shape: Shape? = null,
        properties: DialogProperties = DialogProperties(),
    )

    @Composable
    fun StyleTuningPanel(
        schema: StyleTuningSchema,
        values: Map<String, StyleTuningValue>,
        onValueChange: (key: String, value: StyleTuningValue) -> Unit,
        onReset: () -> Unit,
        modifier: Modifier = Modifier,
        title: String = "风格参数微调",
    )
}
