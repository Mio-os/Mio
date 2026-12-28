package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.model.EffectSettings

/**
 * 风格包声明的非破坏性外置特效暂挂表：
 * 仅在运行时投影有效偏好，绝不篡改用户 DataStore 中的原始持久化设置；
 * 切回常规风格后原偏好立即完整恢复。
 */
@Immutable
data class PreferenceSuspensions(
    val suspendWallpaper: Boolean = false,
    val suspendAvatarSurge: Boolean = false,
    val suspendMessageAnimation: Boolean = false,
    val suspendScrollBounce: Boolean = false,
    val suspendMessageBubble: Boolean = false,
    val suspendColorSchemeTransition: Boolean = false,
) {
    companion object {
        val None: PreferenceSuspensions = PreferenceSuspensions()
    }
}

@Immutable
data class EffectiveEffectPreferences(
    val showWallpaper: Boolean = true,
    val avatarSurge: Boolean = true,
    val messageAnimation: Boolean = false,
    val scrollBounce: Boolean = false,
    val messageBubble: Boolean = true,
    val colorSchemeTransitionEnabled: Boolean = true,
    val suspensions: PreferenceSuspensions = PreferenceSuspensions.None,
)

/**
 * 唯一权威非破坏性外置特效投影器：按 `StylePack.suspensions` 计算运行时有效偏好。
 */
fun resolveEffectiveEffectPreferences(
    effectSettings: EffectSettings,
    suspensions: PreferenceSuspensions,
    messageBubble: Boolean = true,
): EffectiveEffectPreferences = EffectiveEffectPreferences(
    showWallpaper = !suspensions.suspendWallpaper,
    avatarSurge = if (suspensions.suspendAvatarSurge) false else effectSettings.avatarSurge,
    messageAnimation = if (suspensions.suspendMessageAnimation) false else effectSettings.messageAnimation,
    scrollBounce = if (suspensions.suspendScrollBounce) false else effectSettings.scrollBounce,
    messageBubble = if (suspensions.suspendMessageBubble) false else messageBubble,
    colorSchemeTransitionEnabled = !suspensions.suspendColorSchemeTransition,
    suspensions = suspensions,
)

val LocalEffectiveEffectPreferences = staticCompositionLocalOf { EffectiveEffectPreferences() }
