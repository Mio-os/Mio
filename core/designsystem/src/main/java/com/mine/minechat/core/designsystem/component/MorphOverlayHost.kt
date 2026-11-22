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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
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

// 页面级同窗浮层宿主控制器：把形态弹窗投递到当前路由顶层画布，消除 Android Popup 建窗延迟、支持同窗毛玻璃采样，且随页面转场收口
@Stable
class MorphOverlayController {
    internal val entries = mutableStateMapOf<Any, @Composable () -> Unit>()
    internal var hostCoordinates: LayoutCoordinates? = null
    internal var hostSize: IntSize = IntSize.Zero
    internal var hostOriginInRoot: Offset = Offset.Zero

    fun show(key: Any, content: @Composable () -> Unit) {
        entries[key] = content
    }

    fun dismiss(key: Any) {
        entries.remove(key)
    }

    // 换算锚点到本宿主局部坐标：父级发生缩放/平移动画时坐标不变形、不漂移
    internal fun anchorRectInHost(anchorCoords: LayoutCoordinates): Rect {
        val host = hostCoordinates
        return if (host != null && host.isAttached && anchorCoords.isAttached) {
            host.localBoundingBoxOf(anchorCoords, clipBounds = false)
        } else {
            anchorCoords.boundsInRoot().translate(-hostOriginInRoot.x, -hostOriginInRoot.y)
        }
    }

    // 换算根坐标系覆写矩形（如底部胶囊 pillRect）到本宿主局部坐标
    internal fun rootRectInHost(rootRect: Rect): Rect {
        val host = hostCoordinates
        return if (host != null && host.isAttached) {
            val root = host.findRootCoordinates()
            Rect(host.localPositionOf(root, rootRect.topLeft), host.localPositionOf(root, rootRect.bottomRight))
        } else {
            rootRect.translate(-hostOriginInRoot.x, -hostOriginInRoot.y)
        }
    }
}

val LocalMorphOverlay = staticCompositionLocalOf<MorphOverlayController?> { null }

// 挂在每个 NavEntry（页面级）：让形态弹窗画在本页顶层，既零建窗延迟，又绝不跨页浮在新路由之上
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
                    controller.hostCoordinates = coords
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
