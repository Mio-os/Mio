package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal val FullScreenPopupProvider = object : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}

internal val FallbackPopupProperties = PopupProperties(
    focusable = false,
    dismissOnClickOutside = false,
    dismissOnBackPress = false,
    clippingEnabled = false,
)

// 全局同窗浮层宿主控制器：把形态弹窗投递到 App 主窗口最顶层，彻底消除 Android Popup 建窗延迟与跨窗错位
@Stable
class MorphOverlayController {
    internal val entries = mutableStateMapOf<Any, @Composable () -> Unit>()
    internal var hostSize: IntSize = IntSize.Zero
    internal var hostOriginInRoot: Offset = Offset.Zero

    fun show(key: Any, content: @Composable () -> Unit) {
        entries[key] = content
    }

    fun dismiss(key: Any) {
        entries.remove(key)
    }
}

val LocalMorphOverlay = staticCompositionLocalOf<MorphOverlayController?> { null }

// 挂在 App 根层（与 AppSnackbarRoot 同构）：让所有同窗形态弹窗直接画在主窗口顶层画布上
@Composable
fun MorphOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val controller = remember { MorphOverlayController() }
    CompositionLocalProvider(LocalMorphOverlay provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    controller.hostSize = coords.size
                    controller.hostOriginInRoot = coords.positionInRoot()
                },
        ) {
            content()
            controller.entries.forEach { (key, overlay) ->
                androidx.compose.runtime.key(key) {
                    overlay()
                }
            }
        }
    }
}
