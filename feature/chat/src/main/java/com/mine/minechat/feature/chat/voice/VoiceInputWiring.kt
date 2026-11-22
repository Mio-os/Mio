package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.audio.VoiceInputController
import com.mine.minechat.core.audio.VoiceInputState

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

// 语音输入的 UI 接线：权限闸 + 长按起停 + 提示条。
// 授权成功后不自动开录（手指可能已抬起），只提示再长按一次；提示条走全局宿主 AppSnackbarRoot。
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
            snackbar.show("已获得麦克风权限，请再长按一次开始说话", AppSnackbarType.Success)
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

// 一组接线，喂给 ComposerBindings。
internal data class VoiceInputWiring(
    // 输入状态（Recording 时胶囊显示波形/识别中态）。
    val state: StateFlow<VoiceInputState>,
    // 录音实时响度（0..1）——胶囊波形的驱动流。
    val amplitude: StateFlow<Float>,
    val onLongPressStart: () -> Unit,
    val onLongPressEnd: () -> Unit,
)