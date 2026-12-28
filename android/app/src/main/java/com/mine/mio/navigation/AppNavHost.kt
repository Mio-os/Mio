package com.mine.mio.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.RectangleShape
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.component.HomeZoomAnchor
import com.mine.mio.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.mio.core.designsystem.component.LocalSharedTransitionScope
import com.mine.mio.core.editor.source.EditorSessionRegistry
import com.mine.mio.core.editor.source.LocalEditorSessions
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.ChatScreen
import com.mine.mio.feature.chat.SessionConfigScreen
import com.mine.mio.feature.chat.SubagentChatScreen
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import com.mine.mio.feature.chat.navigation.SubagentChatRoute
import com.mine.mio.feature.home.HomeScreen
import com.mine.mio.feature.home.navigation.HomeRoute
import com.mine.mio.feature.userprofile.UserProfileScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.lastOrNull
import com.mine.mio.feature.userprofile.navigation.UserProfileRoute
import org.koin.compose.koinInject

// 应用导航壳：SharedTransitionLayout 全局作用域 + NavDisplay 装配，大块装配拆至同包独立文件。
// 缩放对闸门与通知深链的接线规则见下方各写点注释。
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppNavHost(
    deepLinkSessionId: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
) {
    val backStack = rememberNavBackStack(ChatRoute)
    // 编辑会话注册表：NavHost 级（不是进程单例），供「输入框放大 → 全屏编辑器」跨 Entry 取同一份源
    val editorSessions = remember { EditorSessionRegistry() }
    // 锚点基建：chat 胶囊上报，两层消费
    val homeAnchor = remember { HomeZoomAnchor() }
    // 铺一层不透明页面底色（走 CPU 插槽 pageCanvasColor），防转场露出白色 window 背景或割裂母板/OLED 画布
    val rootCanvas = LocalSurfaceEngine.current.pageCanvasColor(solidColor(SchemeColorSlot.SurfaceContainer))
    Box(
        modifier = Modifier
            .fillMaxSize()
            .surface(SurfaceStyle(SurfaceFill.Solid(rootCanvas)), RectangleShape),
    ) {
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalSharedTransitionScope provides this@SharedTransitionLayout,
                LocalHomeZoomAnchor provides homeAnchor,
                LocalEditorSessions provides editorSessions,
                com.mine.mio.feature.chat.navigation.LocalSessionDirectoryEditor provides { owner, onBack, onOpenFile ->
                    SessionDirectorySlot(owner, onBack, onOpenFile)
                },
            ) {
                AppNavDisplay(
                    backStack = backStack,
                    sharedTransitionScope = this@SharedTransitionLayout,
                    editorSessions = editorSessions,
                    deepLinkSessionId = deepLinkSessionId,
                    onDeepLinkConsumed = onDeepLinkConsumed,
                )
            }
        }
    }
}

// chat ↔ home 的键定义与 pop 载体分流见 NavContentKeys.kt
