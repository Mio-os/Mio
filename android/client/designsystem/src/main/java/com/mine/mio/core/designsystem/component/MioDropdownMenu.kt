package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

private val DefaultMioMenuPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
)

/**
 * 全站标准下拉菜单薄封装（配合宿主 `AppPopover` 满足 `popoverGate` 无焦点/拦截层/返回键收口契约）：
 * 最外层强制内置 `if (!LocalNavForeground.current) return` 守卫，并委托当前 [LocalMioStyleKit] 的 `controlRenderer`。
 */
@Composable
fun MioDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    shape: Shape? = null,
    surfaceSlot: SurfaceSlot = SurfaceSlot.DialogSurface,
    hazeState: HazeState? = null,
    properties: PopupProperties = DefaultMioMenuPopupProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    LocalMioStyleKit.current.controlRenderer.DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        shape = shape,
        surfaceSlot = surfaceSlot,
        hazeState = hazeState,
        properties = properties,
        content = content,
    )
}

/**
 * 全站标准下拉菜单项薄封装，委托当前 [LocalMioStyleKit] 的 `controlRenderer`。
 */
@Composable
fun MioDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors = MenuDefaults.itemColors(
        textColor = MaterialTheme.styleColors.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        trailingIconColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
    ),
    contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
    interactionSource: MutableInteractionSource? = null,
) {
    LocalMioStyleKit.current.controlRenderer.DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    )
}
