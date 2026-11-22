package com.mine.minechat.feature.pets.runtime

import com.mine.minechat.feature.pets.model.PetEnvelope

internal enum class PetHostMode { None, InApp, Overlay }

internal data class PetHostRenderState(
    val active: Boolean = false,
    val windowFit: PetEnvelope.WindowFit? = null,
    val windowX: Int = 0,
    val windowY: Int = 0,
    val inAppMounted: Boolean = false,
    val overlayMounted: Boolean = false,
    val targetHost: PetHostMode = PetHostMode.None,
    val revision: Int = 0,
) {
    val modelReady: Boolean get() = windowFit != null
}

internal data class PetHostTransition(
    val nextState: PetHostRenderState,
    val handoffTarget: PetHostMode? = null,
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
 * 纯函数计算双宿主切换后的挂载状态：
 * - InApp ↔ Overlay 切换期间保留旧宿主直到新宿主首帧呈现，消除闪现；
 * - Overlay → InApp 等 MainActivity 拿到窗口焦点后再挂载应用内宿主，防止进场缩放漂移。
 */
internal fun transitionPetHost(
    current: PetHostRenderState,
    target: PetHostMode,
    active: Boolean,
    windowFocused: Boolean,
): PetHostTransition {
    if (!active || !current.modelReady) {
        return PetHostTransition(
            current.copy(active = active, targetHost = target, inAppMounted = false, overlayMounted = false),
        )
    }
    return when (target) {
        PetHostMode.InApp -> {
            if (current.overlayMounted && !windowFocused) {
                PetHostTransition(current.copy(targetHost = target))
            } else {
                val handingOff = current.overlayMounted
                PetHostTransition(
                    nextState = current.copy(active = true, targetHost = target, inAppMounted = true),
                    handoffTarget = if (handingOff) PetHostMode.InApp else null,
                )
            }
        }
        PetHostMode.Overlay -> {
            val handingOff = current.inAppMounted
            PetHostTransition(
                nextState = current.copy(active = true, targetHost = target, overlayMounted = true),
                handoffTarget = if (handingOff) PetHostMode.Overlay else null,
            )
        }
        PetHostMode.None -> PetHostTransition(
            nextState = current.copy(active = true, targetHost = target, inAppMounted = false, overlayMounted = false),
            markRunningNow = true,
        )
    }
}
