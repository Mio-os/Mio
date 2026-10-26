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

/**
 * 提示条根层宿主（2026-10-26 全局单宿主化，方案对拍 rikkahub `Toaster` / `LocalToaster`）。
 *
 * **为什么有这一层**：旧版每个页面各自 `rememberAppSnackbarState()` 并在自己的 Scaffold/Box 里挂宿主，
 * 于是提示条位置随页面而漂（chat 顶部 overlay / 列表页 Scaffold 底槽 / 弹层内自挂），
 * 且各页参照系不同（Scaffold 根盒、具体 Box、常量推算的 padding）。rikkahub 的做法是**全 App 唯一一处**：
 * 挂在导航容器外层，参照系恒为「Activity 根盒顶边（= 整个窗口）」，避让靠系统 inset 实值。
 *
 * **本层职责**：
 * - 持**唯一**一份 [AppSnackbarState]，经 [LocalAppSnackbarState] 下发全进程；
 *   页面照旧 `rememberAppSnackbarState().show(...)` 即可，拿到的就是这份全局态；
 * - 在内容**之后**声明宿主（同层兄弟，后声明者 z 序在上）⇒ 压在所有路由内容之上；
 * - [AppSnackbarPlacement.Top] + `safeDrawing(Top + Horizontal)` inset 自适应（见 [AppSnackbarHost]）。
 *
 * **边界**：独立窗口层（`ModalBottomSheet` / Dialog）是另一套 window，屏幕级宿主会被它盖住——
 * 那种场合（如 netcapture 详情弹层）仍在层内自挂本地 state + Bottom 宿主，属既定例外。
 * 崩溃兜底页与正常导航同在 `MainActivity.setContent` 内，故共用本层这一份。
 */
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
