package com.mine.mio.core.designsystem.component

import android.annotation.SuppressLint
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

// 系统震动控制器（minSdk = 26，统一走 VibrationEffect.createOneShot）；
// VIBRATE 权限已由 app 清单声明，lint 看不到清单故在实现处抑制
@SuppressLint("MissingPermission")
@Composable
fun rememberVibrator(): (Long) -> Unit {
    val context = LocalContext.current
    val vibrator = remember(context) {
        context.getSystemService(Vibrator::class.java)
    }
    return remember(vibrator) {
        { durationMs ->
            vibrator?.vibrate(
                VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE),
            )
        }
    }
}