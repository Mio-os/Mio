package com.mine.mio.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserTabInfo
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlin.math.roundToInt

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
    val colors = MaterialTheme.colorScheme
    val title = formatDisplayAddress(state.url).ifBlank { stringResource(R.string.browser_tab_untitled) }
    val countSuffix = if (state.tabs.size > 1) " · ${state.tabs.size}" else ""

    Surface(
        modifier = Modifier
            .offset { IntOffset(bounds.x.roundToInt(), bounds.y.roundToInt()) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
            .browserWindowDrag(window) { delta ->
                window.geometry = window.geometry.moveCapsule(delta.x, delta.y, safe, capsule)
            }
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.browser_window_restore)) {
                window.geometry = window.geometry.restore()
            },
        shape = CircleShape,
        color = colors.inverseSurface.copy(alpha = .94f),
        contentColor = colors.inverseOnSurface,
        border = BorderStroke(BrowserWindowDimens.maskBorder, colors.inverseOnSurface.copy(alpha = .12f)),
        shadowElevation = BrowserWindowDimens.shadow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = BrowserWindowDimens.edge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BrowserWindowDimens.edge),
        ) {
            Icon(AppIcons.Chat_Expand, null, Modifier.size(BrowserWindowDimens.icon))
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(
                    text = "$title$countSuffix",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(browserStatusLabel(state.status)),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
            "s1", null, "https://github.com",
            tabs = listOf(BrowserTabInfo("t1", "https://github.com"), BrowserTabInfo("t2", "https://example.com")),
        )
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserWindowCapsule(state, win, BrowserWindowBounds(0f, 0f, 400f, 800f), BrowserWindowSize(200f, 48f))
    }
}
