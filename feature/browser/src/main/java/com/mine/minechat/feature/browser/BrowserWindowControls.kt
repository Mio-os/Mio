package com.mine.minechat.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

/** Only the four small controls intercept touch; the gaps belong to the page below. */
@Composable
internal fun BrowserWindowControls(
    window: BrowserWindowState, area: BrowserWindowSize, bounds: BrowserWindowBounds, onMinimize: () -> Unit,
) {
    val density = LocalDensity.current
    val minimumWidth = with(density) { BrowserWindowDimens.minimumWidth.toPx() }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    Box(Modifier.offset { IntOffset(bounds.x.roundToInt(), bounds.y.roundToInt()) }
        .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
        .padding(BrowserWindowDimens.edge)) {
        BrowserWindowControl(AppIcons.Browser_Minimize, R.string.browser_window_minimize,
            Modifier.align(Alignment.TopStart).size(BrowserTouchTarget), onClick = onMinimize)
        BrowserWindowControl(AppIcons.Chat_More, R.string.browser_window_handle,
            Modifier.align(Alignment.TopCenter).size(BrowserWindowDimens.gripWidth, BrowserTouchTarget)
                .browserWindowDrag(window, onStart = { window.geometry = window.geometry.beginMove(area) }) { delta ->
                    window.geometry = window.geometry.move(delta.x, delta.y, area)
                }, grip = true, onClick = window::toggleTools)
        BrowserWindowControl(if (maximized) AppIcons.Browser_Restore else AppIcons.Chat_Expand,
            if (maximized) R.string.browser_window_restore else R.string.browser_window_maximize,
            Modifier.align(Alignment.TopEnd).size(BrowserTouchTarget),
            onClick = { window.geometry = window.geometry.toggleMaximized() })
        BrowserWindowControl(AppIcons.Browser_Resize, R.string.browser_window_resize,
            Modifier.align(Alignment.BottomEnd).size(BrowserTouchTarget).browserWindowDrag(window) { delta ->
                window.geometry = window.geometry.resize(delta.x, delta.y, area, minimumWidth)
            })
    }
}

@Composable
private fun BrowserWindowControl(
    icon: ImageVector, label: Int, modifier: Modifier, grip: Boolean = false, onClick: (() -> Unit)? = null,
) {
    val description = stringResource(label)
    val colors = MaterialTheme.colorScheme
    val interaction = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Box(modifier.clip(CircleShape).then(interaction).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Surface(
            modifier = if (grip) Modifier.size(BrowserWindowDimens.gripMaskWidth, BrowserWindowDimens.gripMaskHeight)
                else Modifier.size(BrowserWindowDimens.maskSize),
            shape = CircleShape, color = colors.inverseSurface.copy(alpha = .86f), contentColor = colors.inverseOnSurface,
            border = BorderStroke(BrowserWindowDimens.maskBorder, colors.inverseOnSurface.copy(alpha = .12f)),
            shadowElevation = BrowserWindowDimens.maskShadow,
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(BrowserWindowDimens.icon)) }
        }
    }
}

@Preview
@Composable
private fun BrowserWindowControlPreview() {
    MineChatTheme {
        BrowserWindowControl(AppIcons.Browser_Minimize, R.string.browser_window_minimize, Modifier.size(BrowserTouchTarget))
    }
}
