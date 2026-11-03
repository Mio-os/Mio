package com.mine.minechat.feature.chat.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import kotlinx.coroutines.flow.StateFlow

/**
 * 语音输入的 **UI 接线**：权限闸 + 长按起停 + 提示条。
 *
 * ## 权限是异步的，而录音要立即开始——这里定死了「不自动续录」
 *
 * 首次长按、未授权时只能弹系统对话框；等用户点「允许」时，**手指早就抬起来了**。
 * 若此时自动开录，会录到一个「用户已经在放下手机」的片段，且松手事件已经错过
 * ⇒ 录音永不停止（最坏的怪状态）。
 *
 * 故（用户拍板方案一）：**授权成功后不自动开录**，只提示「已授权，请再长按一次」。
 * 代价是一次多余的按压；换来的是状态机永远不进入悬挂态。
 *
 * ## 为什么用 `remember` 持有 pending 标志
 *
 * 权限回调可能在重组后到达（launcher 回调是独立入口）。用 Compose 状态而不是局部变量，
 * 才能让「刚授权过」这件事在回调里被正确读到一次并复位。
 *
 * ## 提示条走全局宿主
 *
 * 本页不新建 SnackbarHost：`AppSnackbarRoot` 在 app 根层唯一挂载（见 `rememberChatSnackbar`，
 * 规则见 `SettingsTabsPage` KDoc 的「全局单宿主化」）。
 */
@Composable
internal fun rememberVoiceInputWiring(
    controller: VoiceInputController,
    snackbar: AppSnackbarState,
    onResult: (String) -> Unit,
): VoiceInputWiring {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok
        if (ok) {
            // 方案一：不自动开录（手指可能已抬起，自动开录会导致永不停止）
            snackbar.show("已获得麦克风权限，请再长按一次开始说话")
        } else {
            snackbar.show("没有麦克风权限，无法使用语音输入", AppSnackbarType.Error)
        }
    }

    // 错误文案 → 提示条（一次性，消费后清空，避免重组时重复弹）
    val state by controller.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.show(it, AppSnackbarType.Error)
            controller.clearError()
        }
    }

    return VoiceInputWiring(
        state = controller.state,
        amplitude = controller.amplitude,
        onLongPressStart = {
            if (granted) {
                controller.onLongPressStart()
            } else {
                // 未授权：弹系统对话框。本帧不录音（见 KDoc「不自动续录」）
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onLongPressEnd = {
            // 未授权时不会有录音在跑；controller 内部也会因 phase 不符而空转，故直接调
            controller.onLongPressEnd(onResult)
        },
    )
}

/** 一组接线，喂给 [com.mine.minechat.feature.chat.composer.ComposerBindings]。 */
internal data class VoiceInputWiring(
    /** 输入状态（Recording 时胶囊显示波形/识别中态）。 */
    val state: StateFlow<VoiceInputState>,
    /** 录音实时响度（0..1）——胶囊波形的驱动流。 */
    val amplitude: StateFlow<Float>,
    val onLongPressStart: () -> Unit,
    val onLongPressEnd: () -> Unit,
)