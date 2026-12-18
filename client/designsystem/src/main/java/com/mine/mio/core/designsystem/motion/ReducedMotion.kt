package com.mine.mio.core.designsystem.motion

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

private const val ReducedMotionTag = "MioReducedMotion"

// 系统「移除动画」实时开关（专供无限循环呼吸脉冲/闪烁动效降级为静态清晰指示器；
// 有限过渡已由 Compose MotionDurationScale 自动响应）。
val LocalReducedMotion = compositionLocalOf { false }

// 优先读系统 Settings.Global.ANIMATOR_DURATION_SCALE（与 ContentObserver 实时同步），
// 读不到时回落 API 26+ ValueAnimator.areAnimatorsEnabled()。
internal fun isSystemReducedMotion(context: Context): Boolean {
    val scale = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            Float.NaN,
        )
    } catch (e: SecurityException) {
        Log.w(ReducedMotionTag, "读取 ANIMATOR_DURATION_SCALE 权限受限，回退 ValueAnimator.areAnimatorsEnabled", e)
        Float.NaN
    } catch (e: RuntimeException) {
        Log.w(ReducedMotionTag, "读取 ANIMATOR_DURATION_SCALE 异常，回退 ValueAnimator.areAnimatorsEnabled", e)
        Float.NaN
    }
    if (scale.isFinite()) return scale <= 0f
    return !ValueAnimator.areAnimatorsEnabled()
}

// 监听系统动画倍率开关，用户切后台关闭动画后切回即可生效，无需重启 App。
@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    var reduced by remember(appContext) { mutableStateOf(isSystemReducedMotion(appContext)) }
    DisposableEffect(appContext) {
        val resolver = appContext.contentResolver
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = isSystemReducedMotion(appContext)
            }
        }
        val registered = if (uri != null) {
            try {
                resolver.registerContentObserver(uri, false, observer)
                true
            } catch (e: SecurityException) {
                Log.w(ReducedMotionTag, "注册 ANIMATOR_DURATION_SCALE 监听受限", e)
                false
            } catch (e: RuntimeException) {
                Log.w(ReducedMotionTag, "注册 ANIMATOR_DURATION_SCALE 监听失败", e)
                false
            }
        } else {
            false
        }
        // 注册瞬间补采一次，消除初始采样与注册之间的竞争窗口。
        reduced = isSystemReducedMotion(appContext)
        onDispose {
            if (registered) {
                try {
                    resolver.unregisterContentObserver(observer)
                } catch (e: RuntimeException) {
                    Log.w(ReducedMotionTag, "注销 ANIMATOR_DURATION_SCALE 监听异常", e)
                }
            }
        }
    }
    return reduced
}
