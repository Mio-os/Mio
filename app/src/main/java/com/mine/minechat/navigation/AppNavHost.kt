package com.mine.minechat.navigation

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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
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
import com.mine.minechat.core.designsystem.component.HomeZoomAnchor
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.LocalSharedTransitionScope
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.ChatScreen
import com.mine.minechat.feature.chat.SessionConfigScreen
import com.mine.minechat.feature.chat.SubagentChatScreen
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.chat.navigation.ChatRoute
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.feature.chat.navigation.SubagentChatRoute
import com.mine.minechat.feature.home.HomeScreen
import com.mine.minechat.feature.home.navigation.HomeRoute
import com.mine.minechat.feature.memory.SessionMemoryScreen
import com.mine.minechat.feature.memory.navigation.MemoryFileEditRoute
import com.mine.minechat.feature.memory.navigation.SessionMemoryRoute
import com.mine.minechat.feature.userprofile.UserProfileScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.lastOrNull
import com.mine.minechat.feature.userprofile.navigation.UserProfileRoute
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
    // 锚点基建：chat 胶囊上报，两层消费
    val homeAnchor = remember { HomeZoomAnchor() }
    // 铺一层不透明页面底色（surface 纯色槽），防转场露出白色 window 背景
    Box(
        modifier = Modifier
            .fillMaxSize()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainer), RectangleShape),
    ) {
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalSharedTransitionScope provides this@SharedTransitionLayout,
                LocalHomeZoomAnchor provides homeAnchor,
            ) {
                AppNavDisplay(
                    backStack = backStack,
                    sharedTransitionScope = this@SharedTransitionLayout,
                    deepLinkSessionId = deepLinkSessionId,
                    onDeepLinkConsumed = onDeepLinkConsumed,
                )
            }
        }
    }
}

// NavDisplay 本体：转场参数 + entryProvider 组装各 feature 路由 ↔ Screen
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AppNavDisplay(
    backStack: NavBackStack<NavKey>,
    sharedTransitionScope: SharedTransitionScope,
    deepLinkSessionId: String?,
    onDeepLinkConsumed: () -> Unit,
) {
    // 「缩放转场对」闸门：chat ↔ home 才是缩放对，其余必须完全在场；
    // 全部 5 个写点每处都先写值再动栈，转场首帧才拿到正确判定
    val zoomNav = remember { mutableStateOf(false) }
    // 配置子页首帧兜底快照：配置盒点击瞬间由 chat 侧送入（同一份 effectiveConfig），push 前先写值
    val configFallback = remember { mutableStateOf<SessionConfig?>(null) }
    // 详情页首帧兜底快照槽（全局铺开，2026-11-10）：各列表点击先写值再 push，entry 读值送屏
    val slots = remember { DetailSnapshotSlots() }
    val navigator: ChatSessionNavigator = koinInject()
    // morph 进行中信号：转场窗口内启用下方 PredictiveBackHandler 抢手势消费
    var morphActive by remember { mutableStateOf(false) }
    // 通知深链消费：先落聊天页再选中目标会话；pop 循环复用缩放对规则（先写闸门再动栈），幂等
    LaunchedEffect(deepLinkSessionId) {
        val sessionId = deepLinkSessionId ?: return@LaunchedEffect
        while (backStack.size > 1) {
            zoomNav.value = backStack.last() is HomeRoute
            backStack.removeLastOrNull()
        }
        navigator.open(sessionId)
        onDeepLinkConsumed()
    }
    NavDisplay(
        backStack = backStack,
        // 守卫：栈只剩启动页时绝不 pop；闸门：pop 掉 home 本身（回聊天）才属缩放对
        onBack = {
            if (backStack.size > 1) {
                zoomNav.value = backStack.last() is HomeRoute
                backStack.removeLastOrNull()
            }
        },
        modifier = Modifier.fillMaxSize(),
        sharedTransitionScope = sharedTransitionScope,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
            // 栈顶门控：转场期间旧页的 BackHandler 失效，返回手势落回 onBack 正常 pop
            rememberForegroundNavEntryDecorator(backStack),
        ),
        // home 走 SinglePane（一等路由页）
        sceneStrategies = remember { listOf(SinglePaneSceneStrategy<NavKey>()) },
        // 转场分流：chat ↔ home 走零视觉时长载体，其余照旧（时长显式给，避开 nav3 默认 700ms）
        transitionSpec = {
            when {
                initialState.key == ChatContentKey && targetState.key == HomeContentKey -> NavTransitions.HomePush
                backStack.size == 1 -> NavTransitions.Fade
                else -> {
                    // 哨兵：闸门说是缩放对却落到 Push = contentKey 公式被库换了，喊出来
                    if (zoomNav.value) MineLog.w("AppNav", "缩放对判定失效：${targetState.key} ≠ ${HomeContentKey}（nav3 换 contentKey 公式？修 AppNavHost 键定义）")
                    NavTransitions.Push
                }
            }
        },
        popTransitionSpec = { homePopTo(zoomNav.value) },
        predictivePopTransitionSpec = { homePopTo(zoomNav.value) },
        entryProvider = entryProvider {
            entry<ChatRoute> {
                ChatZoomPane(
                    visible = chatVisibility(),
                    onMorphActiveChanged = { morphActive = it },
                ) {
                    ChatScreen(
                        // 双击居中胶囊 → 主页（chat 不认识别家路由，app 壳接线）
                        onHomeClick = {
                            if (backStack.none { it == HomeRoute }) {
                                zoomNav.value = true   // 进 home 属缩放对
                                backStack.add(HomeRoute)
                            }
                        },
                        // 配置盒整页路由（chat 家族）+ 会话记忆（memory）
                        onOpenSessionConfig = { target, snapshot ->
                            configFallback.value = snapshot
                            backStack.add(SessionConfigRoute(target))
                        },
                        onOpenSessionMemory = { sid -> backStack.add(SessionMemoryRoute(sid)) },
                        onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                    )
                }
            }
            // 子代理会话页：与主聊天同一页面壳
            entry<SubagentChatRoute> { key ->
                SubagentChatScreen(
                    subagentId = key.subagentId,
                    onBack = { backStack.removeLastOrNull() },
                    onHomeClick = {
                        if (backStack.none { it == HomeRoute }) {
                            zoomNav.value = true
                            backStack.add(HomeRoute)
                        }
                    },
                    onOpenSessionConfig = { target, snapshot ->
                        configFallback.value = snapshot
                        backStack.add(SessionConfigRoute(target))
                    },
                    onOpenSessionMemory = { sid -> backStack.add(SessionMemoryRoute(sid)) },
                    onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                )
            }
            // 会话配置整页：工具内容经 slot 注入（工具正文住 feature:tools）
            entry<SessionConfigRoute> { key ->
                SessionConfigScreen(
                    target = key.target,
                    toolsContent = rememberSessionToolsSlot(),
                    fallbackConfig = configFallback.value,
                    onBack = { backStack.removeLastOrNull() },
                )
            }
            // 会话记忆整页：与全局/助手共用同一身体，点文件进会话级编辑页
            entry<SessionMemoryRoute> { key ->
                SessionMemoryScreen(
                    sessionId = key.sessionId,
                    onBack = { backStack.removeLastOrNull() },
                    onFileClick = { file ->
                        slots.memoryFile.value = file
                        backStack.add(
                            MemoryFileEditRoute(
                                name = file.name,
                                category = file.category.name.lowercase(),
                                scope = "session",
                                sessionId = key.sessionId,
                            ),
                        )
                    },
                    // 点沉淀会话行 → 进该 MEMORY 子会话页（沉淀过程可回看可续话）
                    onOpenMemorySession = { id -> backStack.add(SubagentChatRoute(id)) },
                )
            }
            entry<UserProfileRoute> {
                SharedTransitionBridge {
                    UserProfileScreen(onBack = { backStack.removeLastOrNull() })
                }
            }
            entry<HomeRoute> {
                // home 缩放/淡入由 HomeZoomPane 自理，仅 chat ↔ home 演缩放；
                // SharedTransitionBridge 服务设置页签用户头 ↔ 资料页飞行，对缩放编排零干扰
                HomeZoomPane(visible = homeVisibility(zoomNav.value)) {
                    SharedTransitionBridge {
                        HomeScreen(
                            // 设置主页降为 home 的一个页签，由 app 壳注入（两侧唯一接线点）；
                            // 传统一推栈函数而非 backStack，闸门只写一次
                            settingsSlot = { bottomOverlayInset ->
                                HomeSettingsSlot(
                                    pushSubPage = { key ->
                                        zoomNav.value = false
                                        backStack.add(key)
                                    },
                                    // 悬浮底栏总高传给设置页签垫滚动末端内衬
                                    bottomOverlayInset = bottomOverlayInset,
                                )
                            },
                            // 点 + = 镜像出场回聊天页；守卫：栈顶=home 且深度安全才 pop
                            onPlusClick = {
                                if (backStack.size > 1 && backStack.last() == HomeRoute) {
                                    zoomNav.value = true   // 出 home 回聊天 = 缩放对
                                    backStack.removeLastOrNull()
                                }
                            },
                        )
                    }
                }
            }
            // 设置家族 + 助手全家族 + 酒馆三件套装配见同包独立文件
            settingsEntries(backStack, slots)
            assistantEntries(backStack, slots)
            tavernEntries(backStack, slots)
        },
    )
    // 转场空窗手势拦截：必须放 NavDisplay 之后（OnBackPressedDispatcher LIFO，后注册先拿手势）；
    // morph 窗口内抢到手势即消费，松手过线按 onBack 同款协议 pop，取消则 morph 继续播完
    PredictiveBackHandler(enabled = morphActive) { progress ->
        try {
            // ⚠ 禁用 last()：手势流可能一个值都没发就结束（enabled 翻转/回前台重启时流被收口），
            // last() 抛 NoSuchElementException("Expected at least one element") 且不属 CancellationException，
            // 会直接逃出下面的 catch → 主线程 FATAL（2026-11-12 真机：切后台再回前台崩）。
            // lastOrNull() 同样「等流结束取末值」，空流返回 null ⇒ 不动作、不抛。
            if (progress.lastOrNull() != null && backStack.size > 1) {
                zoomNav.value = backStack.last() is HomeRoute
                backStack.removeLastOrNull()
            }
        } catch (e: CancellationException) {
            throw e
        }
    }
    // 取证探针（BackProbe / VIVO iQOO13 全页面侧滑返回失灵案 2026-11-13）：ProbeGate.ON 时
    // 顶到 LIFO 栈顶接管系统返回——记到达日志 + 按 onBack 同款协议 pop。三态判读：
    // ①健康机（OPPO）有日志且能返回 = 探针自身工作正常；②故障机有日志且能返回 = 派发链活着，
    // 断点在 nav3 内部回调链；③故障机无日志无动作 = 返回派发根本没进 app 进程（桥接/OEM 层）。
    BackHandler(enabled = ProbeGate.ON) {
        MineLog.w("BackProbe", "system back arrived: dispatch chain alive (probe consumed)")
        if (backStack.size > 1) {
            zoomNav.value = backStack.last() is HomeRoute
            backStack.removeLastOrNull()
        }
    }
}

// chat ↔ home 的键定义与 pop 载体分流见 NavContentKeys.kt
