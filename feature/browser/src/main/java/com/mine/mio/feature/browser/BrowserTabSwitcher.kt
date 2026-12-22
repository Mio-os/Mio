package com.mine.mio.feature.browser

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.browser.BrowserTabPreview
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

private val ActiveBorderWidth = 2.dp
private val FaviconSize = 18.dp
private val CloseButtonSize = 28.dp

/**
 * Chrome Android 双列网格标签切换器（对齐 `tab_grid_card_item.xml`）：
 * 顶部新建/计数/关闭栏 + 双列圆角缩略图卡片（顶部站点图标 + 标题 + ×，下方实时页面预览图）。
 */
@Composable
internal fun BrowserTabSwitcher(
    tabs: List<BrowserTabInfo>,
    tabPreviews: Map<String, BrowserTabPreview>,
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
                    .height(48.dp)
                    .padding(horizontal = Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                FilledTonalButton(
                    onClick = onNewTab,
                    contentPadding = PaddingValues(horizontal = Dimens.spacingM, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(AppIcons.Add, null, Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.browser_new_tab),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = Dimens.spacingXs),
                    )
                }
                Text(
                    text = stringResource(R.string.browser_tabs_title, tabs.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDone, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.browser_page),
                        modifier = Modifier.size(BrowserWindowDimens.smallIcon),
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(Dimens.spacingM),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(tabs, key = { it.id }) { tab ->
                    ChromeTabGridCard(
                        tab = tab,
                        preview = tabPreviews[tab.id],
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
private fun ChromeTabGridCard(
    tab: BrowserTabInfo,
    preview: BrowserTabPreview?,
    active: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val host = formatDisplayAddress(tab.url)
    val title = tab.title.ifBlank { host.ifBlank { stringResource(R.string.browser_tab_untitled) } }
    val container = if (active) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val border = if (active) {
        BorderStroke(ActiveBorderWidth, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    val thumbShape = RoundedCornerShape(
        topStart = BrowserWindowDimens.tabThumbTopCorner,
        topEnd = BrowserWindowDimens.tabThumbTopCorner,
        bottomStart = BrowserWindowDimens.tabThumbBottomCorner,
        bottomEnd = BrowserWindowDimens.tabThumbBottomCorner,
    )

    Surface(
        shape = RoundedCornerShape(BrowserWindowDimens.tabCardCorner),
        color = container,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrowserWindowDimens.tabCardHeaderHeight)
                    .padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TabFaviconBadge(favicon = preview?.favicon, host = host)
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose, modifier = Modifier.size(CloseButtonSize)) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.browser_tab_close),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                    .aspectRatio(0.86f)
                    .clip(thumbShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                val thumb = preview?.thumbnail
                if (thumb != null) {
                    val imageBitmap = remember(thumb) { thumb.asImageBitmap() }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(Dimens.spacingS),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Tool_Browser,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                        if (host.isNotBlank()) {
                            Text(
                                text = host,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabFaviconBadge(favicon: Bitmap?, host: String, modifier: Modifier = Modifier) {
    if (favicon != null) {
        val imageBitmap = remember(favicon) { favicon.asImageBitmap() }
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(FaviconSize)
                .clip(CircleShape),
        )
    } else {
        Surface(
            modifier = modifier.size(FaviconSize),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val initial = host.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
                if (initial != null) {
                    Text(
                        text = initial.toString(),
                        style = compactBadgeTextStyle(10.sp, MaterialTheme.colorScheme.primary),
                        maxLines = 1,
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.Tool_Browser,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
            tabPreviews = emptyMap(),
            activeTabId = "t1",
            onSelectTab = {},
            onCloseTab = {},
            onNewTab = {},
            onDone = {},
        )
    }
}
