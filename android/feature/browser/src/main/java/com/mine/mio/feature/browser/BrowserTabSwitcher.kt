package com.mine.mio.feature.browser

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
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
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val SwitcherTopBarHeight = 48.dp
private val SwitcherNewTabHeight = 34.dp
private val SwitcherDividerThickness = 0.5.dp
private val SwitcherEmptyIconSize = 22.dp
private val FaviconSize = 18.dp
private val FaviconBadgePadH = 3.dp
private val FaviconBadgePadV = 1.dp
private val CloseButtonSize = 28.dp
private val FaviconInitialFontSize = 10.sp
private val FaviconFallbackIconSize = 12.dp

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
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
    val iconPack = LocalMioIconPack.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .surface(pageCanvasSurface(pageBg), RectangleShape),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = SwitcherTopBarHeight)
                        .padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    MioTonalButton(
                        onClick = onNewTab,
                        contentPadding = PaddingValues(horizontal = Dimens.spacingM, vertical = 0.dp),
                        modifier = Modifier.height(SwitcherNewTabHeight),
                    ) {
                        Icon(iconPack.resolve(MioIconKey.Add), null, Modifier.size(MaterialTheme.mioIcons.sm))
                        Text(
                            text = stringResource(R.string.browser_new_tab),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(start = Dimens.spacingXs),
                        )
                    }
                    Text(
                        text = stringResource(R.string.browser_tabs_title, tabs.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MioIconButton(onClick = onDone, modifier = Modifier.size(MaterialTheme.mioControls.heightMd)) {
                        Icon(
                            imageVector = iconPack.resolve(MioIconKey.Close),
                            contentDescription = stringResource(R.string.browser_page),
                            modifier = Modifier.size(BrowserWindowDimens.smallIcon),
                        )
                    }
                }
                MioDivider(
                    thickness = SwitcherDividerThickness,
                    color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(Dimens.spacingM),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.compact),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.compact),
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
    val engine = LocalSurfaceEngine.current
    val iconPack = LocalMioIconPack.current
    val cardShape = MaterialTheme.mioShapes.shapeFor(BrowserWindowDimens.tabCardCorner)
    val cardStyle = engine.surface(
        if (active) SurfaceSlot.CardSelected else SurfaceSlot.Card,
    )
    val thumbShape = MaterialTheme.mioShapes.shapeFor(
        topStart = BrowserWindowDimens.tabThumbTopCorner,
        topEnd = BrowserWindowDimens.tabThumbTopCorner,
        bottomStart = BrowserWindowDimens.tabThumbBottomCorner,
        bottomEnd = BrowserWindowDimens.tabThumbBottomCorner,
    )
    val thumbBg = engine.pageCanvasColor()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrowserWindowDimens.tabCardHeaderHeight)
                    .padding(start = MaterialTheme.mioSpacing.compact, end = MaterialTheme.mioSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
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
                MioIconButton(onClick = onClose, modifier = Modifier.size(CloseButtonSize)) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.Close),
                        contentDescription = stringResource(R.string.browser_tab_close),
                        modifier = Modifier.size(MaterialTheme.mioIcons.xs),
                        tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = MaterialTheme.mioSpacing.sm, end = MaterialTheme.mioSpacing.sm, bottom = MaterialTheme.mioSpacing.sm)
                    .aspectRatio(0.86f)
                    .surface(pageCanvasSurface(thumbBg), thumbShape)
                    .clip(thumbShape),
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
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    ) {
                        Icon(
                            imageVector = iconPack.resolve(MioIconKey.ToolBrowser),
                            contentDescription = null,
                            modifier = Modifier.size(SwitcherEmptyIconSize),
                            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                        if (host.isNotBlank()) {
                            Text(
                                text = host,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
    val badgeShape = MaterialTheme.mioShapes.avatar
    if (favicon != null) {
        val imageBitmap = remember(favicon) { favicon.asImageBitmap() }
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(FaviconSize)
                .clip(badgeShape),
        )
    } else {
        val engine = LocalSurfaceEngine.current
        val badgeStyle = engine.surface(SurfaceSlot.Badge)
        val initial = host.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
        if (initial != null) {
            Box(
                modifier = modifier
                    .defaultMinSize(minWidth = FaviconSize, minHeight = FaviconSize)
                    .surface(badgeStyle, badgeShape)
                    .padding(horizontal = FaviconBadgePadH, vertical = FaviconBadgePadV),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initial.toString(),
                    style = compactBadgeTextStyle(
                        FaviconInitialFontSize,
                        engine.badgeContentColor(),
                    ),
                    maxLines = 1,
                )
            }
        } else {
            Box(
                modifier = modifier
                    .size(FaviconSize)
                    .surface(badgeStyle, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.ToolBrowser),
                    contentDescription = null,
                    modifier = Modifier.size(FaviconFallbackIconSize),
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                )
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
