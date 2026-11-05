package com.mine.minechat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarPlacement
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.LocalAppSnackbarState

// 提示条全局唯一宿主：持唯一一份 AppSnackbarState 下发全进程，宿主压在所有路由内容之上（避让走系统 inset）
@Composable
fun AppSnackbarRoot(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = remember { AppSnackbarState() }
    CompositionLocalProvider(LocalAppSnackbarState provides state) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
            AppSnackbarHost(
                state = state,
                modifier = Modifier.align(Alignment.TopCenter),
                placement = AppSnackbarPlacement.Top,
            )
        }
    }
}
