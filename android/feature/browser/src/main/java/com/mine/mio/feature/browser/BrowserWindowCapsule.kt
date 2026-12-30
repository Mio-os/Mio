package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.roundToInt

private val CapsuleFaviconSize = 22.dp
private val CapsuleStatusDotSize = 7.dp

/** 最小化悬浮胶囊：遵循应用主题色板，展示站点图标、标题/标签数与还原入口；AI 操控中带轻呼吸点。 */
@Composable
internal fun BrowserWindowCapsule(
    state: BrowserPanelState,
    window: BrowserWindowState,
    safe: BrowserWindowBounds,
    capsule: BrowserWindowSize,
) {
    val bounds = window.geometry.capsuleBounds(safe, capsule)
    val density = LocalDensity.current
    val description = stringResource(R.string.browser_window_capsule)
    val colors = MaterialTheme.styleColors.colorScheme
    val host = formatDisplayAddress(state.url)
    val title = host.ifBlank { stringResource(R.string.browser_tab_untitled) }
    val countSuffix = if (state.tabs.size > 1) " · ${state.tabs.size}" else ""
    val activeFavicon = state.tabPreviews[state.activeTabId]?.favicon
    val isWorking = state.status == BrowserStatus.Working
    val pillShape = MaterialTheme.mioShapes.pill

    Box(
        modifier = Modifier
            .offset { IntOffset(bounds.x.roundToInt(), bounds.y.roundToInt()) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
            .browserWindowDrag(window) { delta ->
                window.geometry = window.geometry.moveCapsule(delta.x, delta.y, safe, capsule)
            }
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar), pillShape),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .semantics { contentDescription = description }
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.browser_window_restore)) {
                        window.geometry = window.geometry.restore()
                    }
                    .padding(horizontal = MaterialTheme.mioSpacing.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.compact),
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    TabFaviconBadge(favicon = activeFavicon, host = host, modifier = Modifier.size(CapsuleFaviconSize))
                    if (isWorking) {
                        Box(
                            modifier = Modifier
                                .size(CapsuleStatusDotSize)
                                .surface(dataTrackSurface(colors.primary), pillShape),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(
                        text = "$title$countSuffix",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(browserStatusLabel(state.status)),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isWorking) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Expand),
                    contentDescription = null,
                    modifier = Modifier.size(BrowserWindowDimens.smallIcon),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Preview
@Composable
private fun BrowserWindowCapsulePreview() {
    MioTheme {
        val state = BrowserPanelState(
            "s1",
            null,
            "https://github.com",
            status = BrowserStatus.Working,
            tabs = listOf(BrowserTabInfo("t1", "https://github.com"), BrowserTabInfo("t2", "https://example.com")),
        )
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserWindowCapsule(state, win, BrowserWindowBounds(0f, 0f, 400f, 800f), BrowserWindowSize(216f, 48f))
    }
}
