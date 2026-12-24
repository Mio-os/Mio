package com.mine.mio.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

private val OverflowMenuElevation = 8.dp
private val OverflowMenuMinWidth = 212.dp
private val OverflowItemPadH = 14.dp
private val OverflowCheckboxBorder = 1.5.dp
private val OverflowCheckboxIconSize = 13.dp
private val OverflowDividerThickness = 0.5.dp

private val MenuRowHeight = Dimens.touchTargetMin
private val IconStripHeight = Dimens.touchTargetMin
private val CheckboxSize = 18.dp
private val AspectPillCorner = 8.dp

/**
 * Chrome Android 竖三点锚定弹出菜单（对齐 `icon_row_menu_item.xml`，零裸 `DropdownMenu`）：
 * 顶部 5 图标横排（后退/前进/刷新或停止/复制链接/全屏或小窗）+ 浏览项 + AI 操控项 + 窗口控制项。
 */
@Composable
internal fun BrowserOverflowMenu(
    state: BrowserPanelState,
    window: BrowserWindowState,
    actions: BrowserWindowActions,
    maximized: Boolean,
    barPosition: BrowserBarPosition,
    host: BrowserWindowSize,
    onCopyUrl: () -> Unit,
    onToggleMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onToggleBarPosition: () -> Unit,
    onOpenTargets: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLoading = state.status == BrowserStatus.Loading && state.progress in 1..99
    val menuAlign = if (barPosition == BrowserBarPosition.Top) Alignment.TopEnd else Alignment.BottomEnd
    val targetCount = state.snapshot?.elements?.size ?: 0

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(Dimens.spacingS),
        contentAlignment = menuAlign,
    ) {
        val menuShape = LocalMioStyleKit.current.shapes.shapeFor(BrowserWindowDimens.overflowMenuCorner)
        Box(
            modifier = Modifier
                .widthIn(min = OverflowMenuMinWidth, max = BrowserWindowDimens.overflowMenuWidth)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface), menuShape)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}),
        ) {
            Column(
                modifier = Modifier
                    .clip(menuShape)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = MaterialTheme.mioSpacing.xs),
            ) {
                TopIconActionStrip(
                    canGoBack = state.canGoBack,
                    canGoForward = state.canGoForward,
                    hasUrl = state.url.isNotBlank(),
                    isLoading = isLoading,
                    maximized = maximized,
                    onBack = { onDismiss(); actions.onBack() },
                    onForward = { onDismiss(); actions.onForward() },
                    onReloadOrStop = { onDismiss(); actions.onReloadOrStop() },
                    onCopyUrl = { onDismiss(); onCopyUrl() },
                    onToggleMaximize = { onDismiss(); onToggleMaximize() },
                )
                MenuDivider()
                MenuRowItem(
                    icon = AppIcons.Add,
                    label = stringResource(R.string.browser_new_tab),
                    onClick = {
                        onDismiss()
                        actions.onNewTab()
                        window.page = BrowserWindowPage.Web
                    },
                )
                MenuRowItem(
                    icon = AppIcons.Tool_Device,
                    label = stringResource(R.string.browser_desktop_mode),
                    trailing = { ChromeCheckMark(checked = state.desktopMode) },
                    onClick = {
                        onDismiss()
                        actions.onToggleDesktop()
                    },
                )
                MenuRowItem(
                    icon = AppIcons.Layout,
                    label = stringResource(
                        if (barPosition == BrowserBarPosition.Top) R.string.browser_bar_to_bottom
                        else R.string.browser_bar_to_top,
                    ),
                    onClick = {
                        onDismiss()
                        onToggleBarPosition()
                    },
                )
                if (!maximized) {
                    FloatingAspectRow(
                        selected = window.geometry.aspect,
                        onSelect = { aspect ->
                            window.geometry = window.geometry.setAspect(aspect, host)
                            onDismiss()
                        },
                    )
                }
                MenuDivider()
                MenuRowItem(
                    icon = AppIcons.Agent,
                    label = stringResource(
                        if (state.manual) R.string.browser_release_control else R.string.browser_take_over,
                    ),
                    onClick = {
                        onDismiss()
                        actions.onManual()
                    },
                )
                if (!state.manual) {
                    MenuRowItem(
                        icon = AppIcons.Chat_Text,
                        label = stringResource(R.string.browser_numbers),
                        trailing = { ChromeCheckMark(checked = state.numbers) },
                        onClick = {
                            onDismiss()
                            actions.onNumbers()
                        },
                    )
                }
                if (!state.manual && state.snapshot != null) {
                    MenuRowItem(
                        icon = AppIcons.Tool_Goal,
                        label = stringResource(if (state.picking) R.string.browser_pick_active else R.string.browser_pick),
                        tint = if (state.picking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            onDismiss()
                            actions.onPick()
                        },
                    )
                }
                if (state.snapshot != null) {
                    MenuRowItem(
                        icon = AppIcons.Chat_Task,
                        label = stringResource(R.string.browser_targets),
                        trailing = {
                            Text(
                                text = targetCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = {
                            onDismiss()
                            onOpenTargets()
                        },
                    )
                }
                MenuDivider()
                MenuRowItem(
                    icon = AppIcons.Browser_Minimize,
                    label = stringResource(R.string.browser_window_minimize),
                    onClick = {
                        onDismiss()
                        onMinimize()
                    },
                )
                MenuRowItem(
                    icon = AppIcons.Close,
                    label = stringResource(R.string.browser_close),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        onDismiss()
                        actions.onClose()
                    },
                )
            }
        }
    }
}

@Composable
private fun TopIconActionStrip(
    canGoBack: Boolean,
    canGoForward: Boolean,
    hasUrl: Boolean,
    isLoading: Boolean,
    maximized: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onCopyUrl: () -> Unit,
    onToggleMaximize: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IconStripHeight)
            .padding(horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.weight(1f)) {
            Icon(AppIcons.Back, stringResource(R.string.browser_back), Modifier.size(BrowserWindowDimens.icon))
        }
        IconButton(onClick = onForward, enabled = canGoForward, modifier = Modifier.weight(1f)) {
            Icon(AppIcons.Chevron_Right, stringResource(R.string.browser_forward), Modifier.size(BrowserWindowDimens.icon))
        }
        IconButton(onClick = onReloadOrStop, enabled = hasUrl, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (isLoading) AppIcons.Close else AppIcons.Refresh,
                contentDescription = stringResource(if (isLoading) R.string.browser_stop else R.string.browser_reload),
                modifier = Modifier.size(BrowserWindowDimens.icon),
            )
        }
        IconButton(onClick = onCopyUrl, enabled = hasUrl, modifier = Modifier.weight(1f)) {
            Icon(AppIcons.Chat_CopyOutline, stringResource(R.string.browser_copy_url), Modifier.size(BrowserWindowDimens.smallIcon))
        }
        IconButton(onClick = onToggleMaximize, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (maximized) AppIcons.Browser_Restore else AppIcons.Chat_Expand,
                contentDescription = stringResource(if (maximized) R.string.browser_window_restore else R.string.browser_window_maximize),
                modifier = Modifier.size(BrowserWindowDimens.smallIcon),
            )
        }
    }
}

@Composable
private fun MenuRowItem(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MenuRowHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = OverflowItemPadH, vertical = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(BrowserWindowDimens.smallIcon),
            tint = if (tint == MaterialTheme.colorScheme.onSurface) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                tint
            },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
private fun ChromeCheckMark(checked: Boolean) {
    Surface(
        modifier = Modifier.size(CheckboxSize),
        shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupInnerCorner),
        color = if (checked) MaterialTheme.colorScheme.primary else Color.Transparent,
        border = if (checked) null else BorderStroke(OverflowCheckboxBorder, MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        if (checked) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AppIcons.Settings_Check,
                    contentDescription = null,
                    modifier = Modifier.size(OverflowCheckboxIconSize),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun FloatingAspectRow(
    selected: BrowserWindowAspect,
    onSelect: (BrowserWindowAspect) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = OverflowItemPadH, vertical = MaterialTheme.mioSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val engine = LocalSurfaceEngine.current
        val pillShape = LocalMioStyleKit.current.shapes.shapeFor(AspectPillCorner)
        BrowserWindowAspect.entries.forEach { aspect ->
            val active = aspect == selected
            val slot = if (active) SurfaceSlot.ControlRaised else SurfaceSlot.ControlInset
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Dimens.touchTargetMin)
                    .surface(engine.surface(slot), pillShape),
                contentAlignment = Alignment.Center,
                propagateMinConstraints = true,
            ) {
                Box(
                    modifier = Modifier
                        .clip(pillShape)
                        .clickable(role = Role.Button) { onSelect(aspect) }
                        .padding(horizontal = Dimens.spacingXs, vertical = Dimens.spacingXs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = aspect.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.xs),
        thickness = OverflowDividerThickness,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
}

@Preview(showBackground = true)
@Composable
private fun BrowserOverflowMenuPreview() {
    MioTheme {
        val state = BrowserPanelState("s1", null, "https://github.com", canGoBack = true, desktopMode = true)
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserOverflowMenu(
            state = state,
            window = win,
            actions = BrowserWindowActions(),
            maximized = false,
            barPosition = BrowserBarPosition.Top,
            host = BrowserWindowSize(400f, 800f),
            onCopyUrl = {},
            onToggleMaximize = {},
            onMinimize = {},
            onToggleBarPosition = {},
            onOpenTargets = {},
            onDismiss = {},
        )
    }
}
