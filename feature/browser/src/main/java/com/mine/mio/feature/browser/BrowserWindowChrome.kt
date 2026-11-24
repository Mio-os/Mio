package com.mine.mio.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

private val FullScreenCorner = 0.dp

// 浏览器完整外壳：顶栏地址栏 + 正文/新标签/多窗口/工具/控件筛选视图 + 底部导航栏。
@Composable
internal fun BrowserWindowContent(
    state: BrowserPanelState,
    window: BrowserWindowState,
    actions: BrowserWindowActions,
    area: BrowserWindowSize,
    visible: Boolean,
    onMinimize: () -> Unit,
    onResize: (Float, Float) -> Unit,
) {
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val shape = RoundedCornerShape(if (maximized) FullScreenCorner else BrowserWindowDimens.corner)
    val border = if (maximized) null else BorderStroke(BrowserWindowDimens.border, MaterialTheme.colorScheme.outlineVariant)

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = border,
        shadowElevation = if (maximized) 0.dp else BrowserWindowDimens.shadow,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            BrowserTopBar(
                state = state,
                window = window,
                area = area,
                maximized = maximized,
                onNavigate = actions.onNavigate,
                onReloadOrStop = actions.onReloadOrStop,
                onMinimize = onMinimize,
                onToggleMaximize = { window.geometry = window.geometry.toggleMaximized() },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val showWeb = visible && window.page == BrowserWindowPage.Web && state.url.isNotBlank()
                BrowserViewport(state.view, interactive = showWeb)
                if (window.page == BrowserWindowPage.Web && state.url.isBlank()) {
                    BrowserBlankTab(onFocusAddress = { window.editingUrl = true })
                }
                when (window.page) {
                    BrowserWindowPage.Web -> Unit
                    BrowserWindowPage.Tabs -> BrowserTabSwitcher(
                        tabs = state.tabs,
                        activeTabId = state.activeTabId,
                        onSelectTab = { id ->
                            actions.onSwitchTab(id)
                            window.page = BrowserWindowPage.Web
                        },
                        onCloseTab = actions.onCloseTab,
                        onNewTab = {
                            actions.onNewTab()
                            window.page = BrowserWindowPage.Web
                            window.editingUrl = true
                        },
                        onDone = { window.page = BrowserWindowPage.Web },
                    )
                    BrowserWindowPage.Tools -> BrowserWindowTools(
                        state = state,
                        window = window,
                        actions = actions,
                        area = area,
                    )
                    BrowserWindowPage.Targets -> BrowserTargets(
                        snapshot = state.snapshot,
                        onSelect = {
                            actions.onSelect(it)
                            window.page = BrowserWindowPage.Web
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            BrowserBottomBar(
                state = state,
                window = window,
                maximized = maximized,
                onBack = actions.onBack,
                onForward = actions.onForward,
                onNewTab = {
                    actions.onNewTab()
                    window.page = BrowserWindowPage.Web
                    window.editingUrl = true
                },
                onToggleTabs = { window.togglePage(BrowserWindowPage.Tabs) },
                onToggleTools = { window.togglePage(BrowserWindowPage.Tools) },
                onResize = onResize,
            )
        }
    }
}

@Composable
private fun BrowserBlankTab(onFocusAddress: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.browser_blank_title), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onFocusAddress) { Text(stringResource(R.string.browser_address_hint)) }
            }
        }
    }
}

@Composable
private fun BrowserWindowTools(
    state: BrowserPanelState,
    window: BrowserWindowState,
    actions: BrowserWindowActions,
    area: BrowserWindowSize,
) {
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                Text(
                    text = stringResource(R.string.browser_section_aspect),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    BrowserWindowAspect.entries.forEach { aspect ->
                        FilterChip(
                            selected = window.geometry.aspect == aspect && window.geometry.mode == BrowserWindowMode.Floating,
                            onClick = {
                                window.geometry = window.geometry.setAspect(aspect, area)
                                window.page = BrowserWindowPage.Web
                            },
                            label = { Text(aspect.label) },
                        )
                    }
                }
            }
            CardGroup(title = { Text(stringResource(R.string.browser_section_browse)) }) {
                item(
                    headlineContent = { Text(stringResource(R.string.browser_desktop_mode)) },
                    trailingContent = {
                        Switch(checked = state.desktopMode, onCheckedChange = { actions.onToggleDesktop() })
                    },
                )
                if (state.url.isNotBlank()) {
                    item(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("url", state.url))
                            window.page = BrowserWindowPage.Web
                        },
                        headlineContent = { Text(stringResource(R.string.browser_copy_url)) },
                    )
                }
            }
            CardGroup(title = { Text(stringResource(R.string.browser_section_agent)) }) {
                item(
                    onClick = { actions.onManual(); window.page = BrowserWindowPage.Web },
                    headlineContent = { Text(stringResource(if (state.manual) R.string.browser_release_control else R.string.browser_take_over)) },
                )
                if (state.snapshot != null) {
                    item(
                        onClick = { window.page = BrowserWindowPage.Targets },
                        headlineContent = { Text(stringResource(R.string.browser_targets)) },
                    )
                }
                if (!state.manual && state.snapshot != null) {
                    item(
                        onClick = { actions.onPick(); window.page = BrowserWindowPage.Web },
                        headlineContent = { Text(stringResource(if (state.picking) R.string.browser_pick_active else R.string.browser_pick)) },
                    )
                }
                if (!state.manual) {
                    item(
                        onClick = { actions.onNumbers(); window.page = BrowserWindowPage.Web },
                        headlineContent = { Text(stringResource(if (state.numbers) R.string.browser_hide_numbers else R.string.browser_numbers)) },
                    )
                }
            }
            TextButton(
                onClick = actions.onClose,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.browser_close))
            }
        }
    }
}

internal fun browserStatusLabel(status: BrowserStatus): Int = when (status) {
    BrowserStatus.Loading -> R.string.browser_loading
    BrowserStatus.Ready -> R.string.browser_ready
    BrowserStatus.Working -> R.string.browser_working
    BrowserStatus.NeedsVisiblePage -> R.string.browser_needs_visible
    BrowserStatus.Manual -> R.string.browser_manual
    BrowserStatus.Unavailable -> R.string.browser_unavailable
    BrowserStatus.Failed -> R.string.browser_failed
    BrowserStatus.RendererGone -> R.string.browser_renderer_gone
}

@Preview(showBackground = true)
@Composable
private fun BrowserWindowToolsPreview() {
    MioTheme {
        val state = BrowserPanelState("s1", null, "https://github.com/octocat/Hello-World", desktopMode = true)
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserWindowTools(state, win, BrowserWindowActions(), BrowserWindowSize(400f, 800f))
    }
}
