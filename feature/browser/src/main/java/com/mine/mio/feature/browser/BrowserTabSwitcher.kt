package com.mine.mio.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

private val TabCardCorner = 14.dp
private val ActiveBorderWidth = 1.5.dp
private val CloseButtonSize = 32.dp

// 多标签页管理面板：列出所有已开窗口，支持切换、新建窗口与单个关闭。
@Composable
internal fun BrowserTabSwitcher(
    tabs: List<BrowserTabInfo>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = stringResource(R.string.browser_tabs_title, tabs.size),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = onNewTab, contentPadding = PaddingValues(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs)) {
                    Icon(AppIcons.Add, null, Modifier.size(16.dp))
                    Text(stringResource(R.string.browser_new_tab), Modifier.padding(start = Dimens.spacingXs))
                }
                TextButton(onClick = onDone) { Text(stringResource(R.string.browser_page)) }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                items(tabs, key = { it.id }) { tab ->
                    TabCard(
                        tab = tab,
                        active = tab.id == activeTabId,
                        onClick = { onSelectTab(tab.id) },
                        onClose = { onCloseTab(tab.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabCard(
    tab: BrowserTabInfo,
    active: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val container = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f)
    else MaterialTheme.colorScheme.surfaceContainerLow
    val border = if (active) BorderStroke(ActiveBorderWidth, MaterialTheme.colorScheme.primary)
    else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))

    Surface(
        shape = RoundedCornerShape(TabCardCorner),
        color = container,
        border = border,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tab.title.ifBlank { formatDisplayAddress(tab.url).ifBlank { stringResource(R.string.browser_tab_untitled) } },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tab.url.isNotBlank()) {
                    Text(
                        text = formatDisplayAddress(tab.url),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(CloseButtonSize)) {
                Icon(AppIcons.Close, stringResource(R.string.browser_tab_close), Modifier.size(16.dp))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserTabSwitcherPreview() {
    MioTheme {
        BrowserTabSwitcher(
            tabs = listOf(
                BrowserTabInfo("t1", "https://github.com/octocat/Hello-World", "octocat/Hello-World"),
                BrowserTabInfo("t2", "https://example.com", "Example Domain"),
                BrowserTabInfo("t3", "", ""),
            ),
            activeTabId = "t1",
            onSelectTab = {},
            onCloseTab = {},
            onNewTab = {},
            onDone = {},
        )
    }
}
