package com.mine.minechat.feature.browser

import android.net.Uri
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
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.browser.BrowserPanelState
import com.mine.minechat.core.designsystem.icon.AppIcons
import kotlin.math.roundToInt

@Composable
internal fun BrowserWindowCapsule(
    state: BrowserPanelState, window: BrowserWindowState, safe: BrowserWindowBounds, capsule: BrowserWindowSize,
) {
    val bounds = window.geometry.capsuleBounds(safe, capsule)
    val density = LocalDensity.current
    val description = stringResource(R.string.browser_window_capsule)
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.offset { IntOffset(bounds.x.roundToInt(), bounds.y.roundToInt()) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
            .browserWindowDrag(window) { delta ->
                window.geometry = window.geometry.moveCapsule(delta.x, delta.y, safe, capsule)
            }.semantics { contentDescription = description }
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.browser_window_restore)) {
                window.geometry = window.geometry.restore()
            },
        shape = CircleShape, color = colors.inverseSurface.copy(alpha = .92f), contentColor = colors.inverseOnSurface,
        border = BorderStroke(BrowserWindowDimens.maskBorder, colors.inverseOnSurface.copy(alpha = .12f)),
        shadowElevation = BrowserWindowDimens.shadow,
    ) {
        Row(Modifier.padding(horizontal = BrowserWindowDimens.edge), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BrowserWindowDimens.edge)) {
            Icon(AppIcons.Chat_Expand, null, Modifier.size(BrowserWindowDimens.icon))
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(Uri.parse(state.url).host.orEmpty(), style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(browserStatusLabel(state.status)), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
