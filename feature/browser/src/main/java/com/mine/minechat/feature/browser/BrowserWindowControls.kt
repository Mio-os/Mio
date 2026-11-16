package com.mine.minechat.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import kotlin.math.min
import kotlin.math.roundToInt

/** Controls belong to the page, not to the screen: this row is placed in the fixed viewport's own pixels and the
 * page's single scale draws it, so every gap and icon stays relative at every window size. A 30% window is a
 * snapshot parked beside other content, so tiny — even awkward to hit — controls are the intended state there;
 * enlarge to operate. System-bar margins are counted once and stay page-relative: no second avoidance, and no
 * clamping back to the screen's safe area (that is what used to push the row out of a shrunk page).
 * Only the four small controls intercept touch; the gaps belong to the page below.
 */
@Composable
internal fun BrowserWindowControls(
    window: BrowserWindowState, area: BrowserWindowSize, viewport: BrowserWindowSize,
    insets: BrowserPageInsets, scale: Float, onMinimize: () -> Unit, onResize: (Float, Float) -> Unit,
) {
    val density = LocalDensity.current
    val touch = insets.touch
    val row = browserControlArea(viewport, insets)
    val grip = min(with(density) { BrowserWindowDimens.gripWidth.toPx() }, (row.width - touch * 2f).coerceAtLeast(0f))
    // Deltas arrive in the page's own pixels (the page scale is undone for hit testing); geometry is host pixels.
    val toHost = { delta: Float -> delta * scale }
    val touchDp = with(density) { touch.toDp() }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    Box(Modifier.fillMaxSize()) {
        BrowserWindowControl(AppIcons.Browser_Minimize, R.string.browser_window_minimize,
            Modifier.offsetAt(row.x, row.y).size(touchDp), onClick = onMinimize)
        BrowserWindowControl(AppIcons.Chat_More, R.string.browser_window_handle,
            Modifier.offsetAt(row.x + (row.width - grip) / 2f, row.y).size(with(density) { grip.toDp() }, touchDp)
                .browserWindowDrag(window, onStart = { window.geometry = window.geometry.beginMove(area) }) { delta ->
                    window.geometry = window.geometry.move(toHost(delta.x), toHost(delta.y), area)
                }, grip = true, onClick = window::toggleTools)
        BrowserWindowControl(if (maximized) AppIcons.Browser_Restore else AppIcons.Chat_Expand,
            if (maximized) R.string.browser_window_restore else R.string.browser_window_maximize,
            Modifier.offsetAt(row.right - touch, row.y).size(touchDp),
            onClick = { window.geometry = window.geometry.toggleMaximized() })
        BrowserWindowControl(AppIcons.Browser_Resize, R.string.browser_window_resize,
            Modifier.offsetAt(row.right - touch, row.bottom - touch).size(touchDp)
                .browserWindowDrag(window) { delta -> onResize(toHost(delta.x), toHost(delta.y)) })
    }
}

/** Row coordinates are page pixels of the fixed viewport, which is exactly this layout's own coordinate space. */
private fun Modifier.offsetAt(x: Float, y: Float) = offset { IntOffset(x.roundToInt(), y.roundToInt()) }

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
