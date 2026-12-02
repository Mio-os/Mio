package com.mine.mio.feature.pets.runtime

import com.mine.mio.core.pets.engine.PetBubbleMessage
import com.mine.mio.core.pets.engine.PetEdge
import com.mine.mio.core.pets.engine.PetWindowSize

internal enum class PetHostMode { None, InApp, Overlay }

internal data class PetHostRenderState(
    val active: Boolean = false,
    val windowSize: PetWindowSize? = null,
    val windowX: Int = 0,
    val windowY: Int = 0,
    val inAppMounted: Boolean = false,
    val overlayMounted: Boolean = false,
    val targetHost: PetHostMode = PetHostMode.None,
    val peekingEdge: PetEdge? = null,
    val bubble: PetBubbleMessage? = null,
    val revision: Int = 0,
) {
    val packReady: Boolean get() = windowSize != null
}

internal data class PetHostTransition(
    val nextState: PetHostRenderState,
    val markRunningNow: Boolean = false,
)

internal fun resolvePetHost(
    active: Boolean,
    appForeground: Boolean,
    showInApp: Boolean,
    showOutsideApp: Boolean,
    hasOverlayPermission: Boolean,
): PetHostMode = when {
    !active -> PetHostMode.None
    appForeground -> if (showInApp) PetHostMode.InApp else PetHostMode.None
    else -> if (showOutsideApp && hasOverlayPermission) PetHostMode.Overlay else PetHostMode.None
}

/**
 * 纯函数计算双宿主挂载状态：纯 2D 帧动画零 GL 表面切换开销，可直接精确切换到目标宿主。
 */
internal fun transitionPetHost(
    current: PetHostRenderState,
    target: PetHostMode,
    active: Boolean,
    windowFocused: Boolean,
): PetHostTransition {
    if (!active || !current.packReady) {
        return PetHostTransition(
            current.copy(active = active, targetHost = target, inAppMounted = false, overlayMounted = false),
        )
    }
    return when (target) {
        PetHostMode.InApp -> {
            if (current.overlayMounted && !windowFocused) {
                PetHostTransition(current.copy(targetHost = target))
            } else {
                PetHostTransition(
                    nextState = current.copy(active = true, targetHost = target, inAppMounted = true, overlayMounted = false),
                    markRunningNow = true,
                )
            }
        }
        PetHostMode.Overlay -> PetHostTransition(
            nextState = current.copy(active = true, targetHost = target, inAppMounted = false, overlayMounted = true),
            markRunningNow = true,
        )
        PetHostMode.None -> PetHostTransition(
            nextState = current.copy(active = true, targetHost = target, inAppMounted = false, overlayMounted = false),
            markRunningNow = true,
        )
    }
}
