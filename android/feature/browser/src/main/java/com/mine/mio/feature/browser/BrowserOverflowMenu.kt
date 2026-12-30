package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.outlinedTransparentSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val OverflowMenuMinWidth = 212.dp
private val OverflowItemPadH = 14.dp
private val OverflowCheckboxBorder = 1.5.dp
private val OverflowCheckboxIconSize = 13.dp
private val OverflowDividerThickness = 0.5.dp

private val MenuRowHeight = 42.dp
private val IconStripHeight = 44.dp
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
    val iconPack = LocalMioIconPack.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(Dimens.spacingS),
        contentAlignment = menuAlign,
    ) {
        val menuShape = MaterialTheme.mioShapes.shapeFor(BrowserWindowDimens.overflowMenuCorner)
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
                    icon = iconPack.resolve(MioIconKey.Add),
                    label = stringResource(R.string.browser_new_tab),
                    onClick = {
                        onDismiss()
                        actions.onNewTab()
                        window.page = BrowserWindowPage.Web
                    },
                )
                MenuRowItem(
                    icon = iconPack.resolve(MioIconKey.ToolDevice),
                    label = stringResource(R.string.browser_desktop_mode),
                    trailing = { ChromeCheckMark(checked = state.desktopMode) },
                    onClick = {
                        onDismiss()
                        actions.onToggleDesktop()
                    },
                )
                MenuRowItem(
                    icon = iconPack.resolve(MioIconKey.Layout),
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
                    icon = iconPack.resolve(MioIconKey.AiAgent),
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
                        icon = iconPack.resolve(MioIconKey.ChatText),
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
                        icon = iconPack.resolve(MioIconKey.ToolGoal),
                        label = stringResource(if (state.picking) R.string.browser_pick_active else R.string.browser_pick),
                        tint = if (state.picking) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.onSurface,
                        onClick = {
                            onDismiss()
                            actions.onPick()
                        },
                    )
                }
                if (state.snapshot != null) {
                    MenuRowItem(
                        icon = iconPack.resolve(MioIconKey.ChatTask),
                        label = stringResource(R.string.browser_targets),
                        trailing = {
                            Text(
                                text = targetCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
                    icon = iconPack.resolve(MioIconKey.Collapse),
                    label = stringResource(R.string.browser_window_minimize),
                    onClick = {
                        onDismiss()
                        onMinimize()
                    },
                )
                MenuRowItem(
                    icon = iconPack.resolve(MioIconKey.Close),
                    label = stringResource(R.string.browser_close),
                    tint = MaterialTheme.styleColors.colorScheme.error,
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
    val iconPack = LocalMioIconPack.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IconStripHeight)
            .padding(horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        MioIconButton(onClick = onBack, enabled = canGoBack, modifier = Modifier.weight(1f)) {
            Icon(iconPack.resolve(MioIconKey.Back), stringResource(R.string.browser_back), Modifier.size(BrowserWindowDimens.icon))
        }
        MioIconButton(onClick = onForward, enabled = canGoForward, modifier = Modifier.weight(1f)) {
            Icon(iconPack.resolve(MioIconKey.ChevronRight), stringResource(R.string.browser_forward), Modifier.size(BrowserWindowDimens.icon))
        }
        MioIconButton(onClick = onReloadOrStop, enabled = hasUrl, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = iconPack.resolve(if (isLoading) MioIconKey.Close else MioIconKey.Refresh),
                contentDescription = stringResource(if (isLoading) R.string.browser_stop else R.string.browser_reload),
                modifier = Modifier.size(BrowserWindowDimens.icon),
            )
        }
        MioIconButton(onClick = onCopyUrl, enabled = hasUrl, modifier = Modifier.weight(1f)) {
            Icon(iconPack.resolve(MioIconKey.Copy), stringResource(R.string.browser_copy_url), Modifier.size(BrowserWindowDimens.smallIcon))
        }
        MioIconButton(onClick = onToggleMaximize, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = iconPack.resolve(if (maximized) MioIconKey.Restore else MioIconKey.Expand),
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
    tint: Color = MaterialTheme.styleColors.colorScheme.onSurface,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(MenuRowHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = OverflowItemPadH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(BrowserWindowDimens.smallIcon),
            tint = if (tint == MaterialTheme.styleColors.colorScheme.onSurface) {
                MaterialTheme.styleColors.colorScheme.onSurfaceVariant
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
    val checkShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupInnerCorner)
    val checkStyle = if (checked) {
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
    } else {
        outlinedTransparentSurface(
            borderColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            borderWidth = OverflowCheckboxBorder,
        )
    }
    Box(
        modifier = Modifier
            .size(CheckboxSize)
            .surface(checkStyle, checkShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                contentDescription = null,
                modifier = Modifier.size(OverflowCheckboxIconSize),
                tint = LocalMioStyleKit.current.controlRenderer.selectedCardContentColor(),
            )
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
        val pillShape = MaterialTheme.mioShapes.shapeFor(AspectPillCorner)
        BrowserWindowAspect.entries.forEach { aspect ->
            val active = aspect == selected
            val slot = if (active) SurfaceSlot.ControlRaised else SurfaceSlot.ControlInset
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(MaterialTheme.mioControls.heightXs)
                    .surface(engine.surface(slot), pillShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(pillShape)
                        .clickable(role = Role.Button) { onSelect(aspect) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = aspect.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) {
                            MaterialTheme.styleColors.colorScheme.primary
                        } else {
                            MaterialTheme.styleColors.colorScheme.onSurfaceVariant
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
    MioDivider(
        modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.xs),
        thickness = OverflowDividerThickness,
        color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.6f),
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
