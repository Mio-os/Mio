package com.mine.mio.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

private val NavButtonSize = 40.dp
private val TabBadgeBorder = 1.5.dp

// 浏览器底部导航栏：后退 / 前进 / 新建窗口 / 标签页数切换 / 更多工具；小窗态最右侧带自由缩放拖柄。
@Composable
internal fun BrowserBottomBar(
    state: BrowserPanelState,
    window: BrowserWindowState,
    maximized: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNewTab: () -> Unit,
    onToggleTabs: () -> Unit,
    onToggleTools: () -> Unit,
    onResize: (Float, Float) -> Unit,
) {
    val barHeight = if (maximized) BrowserWindowDimens.bottomBarHeight else BrowserWindowDimens.floatingBottomBarHeight
    val tabCount = state.tabs.size.coerceAtLeast(1)

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(modifier = Modifier.fillMaxWidth().then(if (maximized) Modifier.navigationBarsPadding() else Modifier)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .padding(horizontal = Dimens.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = onBack, enabled = state.canGoBack, modifier = Modifier.size(NavButtonSize)) {
                    Icon(AppIcons.Chevron_Left, stringResource(R.string.browser_back), Modifier.size(BrowserWindowDimens.icon))
                }
                IconButton(onClick = onForward, enabled = state.canGoForward, modifier = Modifier.size(NavButtonSize)) {
                    Icon(AppIcons.Chevron_Right, stringResource(R.string.browser_forward), Modifier.size(BrowserWindowDimens.icon))
                }
                IconButton(onClick = onNewTab, modifier = Modifier.size(NavButtonSize)) {
                    Icon(AppIcons.Add, stringResource(R.string.browser_new_tab), Modifier.size(BrowserWindowDimens.icon))
                }
                TabCountButton(
                    count = tabCount,
                    selected = window.page == BrowserWindowPage.Tabs,
                    onClick = onToggleTabs,
                )
                IconButton(onClick = onToggleTools, modifier = Modifier.size(NavButtonSize)) {
                    Icon(
                        imageVector = AppIcons.Chat_More,
                        contentDescription = stringResource(R.string.browser_more),
                        modifier = Modifier.size(BrowserWindowDimens.icon),
                        tint = if (window.page == BrowserWindowPage.Tools) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (!maximized) {
                    val resizeDesc = stringResource(R.string.browser_window_resize)
                    Box(
                        modifier = Modifier
                            .size(NavButtonSize)
                            .browserWindowDrag(window) { delta -> onResize(delta.x, delta.y) }
                            .semantics { contentDescription = resizeDesc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.Browser_Resize,
                            contentDescription = null,
                            modifier = Modifier.size(BrowserWindowDimens.smallIcon),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabCountButton(count: Int, selected: Boolean, onClick: () -> Unit) {
    val desc = stringResource(R.string.browser_tabs_button)
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(NavButtonSize)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(BrowserWindowDimens.tabBadgeSize),
            shape = RoundedCornerShape(BrowserWindowDimens.tabBadgeCorner),
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(TabBadgeBorder, tint),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = if (count > 99) "99+" else count.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tint,
                    maxLines = 1,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserBottomBarPreview() {
    MioTheme {
        val state = BrowserPanelState(
            sessionId = "s1",
            view = null,
            url = "https://github.com",
            canGoBack = true,
            canGoForward = false,
            tabs = listOf(BrowserTabInfo("t1", "https://github.com"), BrowserTabInfo("t2", "https://example.com")),
        )
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserBottomBar(state, win, maximized = false, {}, {}, {}, {}, {}, { _, _ -> })
    }
}
