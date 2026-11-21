package com.mine.minechat.feature.chat

import android.os.IBinder
import android.view.View
import android.view.WindowManager.LayoutParams
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

private const val visibilityComputer = "com.android.server.inputmethod.ImeVisibilityStateComputer"
private const val windowManager = "com.android.server.wm.WindowManagerService"

/** 模拟侧栏打开后键盘已收起，窗口管理器没有可恢复的 IME 可见快照。 */
@Implements(className = "$windowManager\$LocalService", isInAndroidSdk = false)
class NoImeSnapshotWindowManager {
    @Implementation
    fun shouldRestoreImeVisibility(@Suppress("UNUSED_PARAMETER") token: IBinder?): Boolean = false
}

/** 在普通应用窗口重新获得 IME 焦点时，用 API 36 实际的系统服务方法计算显示或隐藏原因。 */
@Suppress("DEPRECATION")
internal fun android36ImeReason(focusedView: View, forwardNavigation: Boolean): String? {
    val windowService = Class.forName("$windowManager\$LocalService")
        .getDeclaredConstructor(Class.forName(windowManager))
        .apply { isAccessible = true }
        .newInstance(null as Any?)
    val policyType = Class.forName(visibilityComputer)
    // adjustResize 分支只查询窗口的恢复策略。此处无需启动输入法、用户和显示服务。
    val policy = policyType.declaredConstructors.single { it.parameterCount == 6 }
        .apply { isAccessible = true }
        .newInstance(null, null, windowService, null, null, 0)

    val mode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
        (if (forwardNavigation) LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION else 0)
    val editor = focusedView.onCheckIsTextEditor()
    val stateType = Class.forName("$visibilityComputer\$ImeTargetWindowState")
    val state = stateType.declaredConstructors.single { it.parameterCount == 5 }
        .apply { isAccessible = true }
        // softInputMode, windowFlags, imeFocusChanged, hasFocusedEditor, startInputByGainFocus
        .newInstance(mode, 0, true, editor, true)
    val compute = policyType.getDeclaredMethod(
        "computeState", stateType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
    ).apply { isAccessible = true }
    // 最后一个参数 imeRequestedVisible=false：抽屉已收键盘，应用没有新的显示请求。
    val result = compute.invoke(policy, state, editor, false) ?: return null

    val reason = result.javaClass.getDeclaredMethod("getReason")
        .apply { isAccessible = true }
        .invoke(result)
    return Class.forName("com.android.internal.inputmethod.InputMethodDebug")
        .getMethod("softInputDisplayReasonToString", Int::class.javaPrimitiveType)
        .invoke(null, reason) as String
}
