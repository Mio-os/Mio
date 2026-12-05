package com.mine.mio.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import kotlinx.coroutines.flow.collect
import org.koin.compose.koinInject
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.editor.source.EditorSessionRegistry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.ChatScreen
import com.mine.mio.feature.automation.navigation.AutomationRoute
import com.mine.mio.feature.chat.SubagentChatScreen
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.chat.navigation.ChatRoute
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import com.mine.mio.feature.chat.navigation.SubagentChatRoute
import com.mine.mio.feature.home.HomeScreen
import com.mine.mio.feature.pets.PetsRoute
import com.mine.mio.feature.pets.config.PetConfigRoute
import com.mine.mio.feature.pets.models.PetModelsDestination
import com.mine.mio.feature.pets.models.PetModelsRoute
import com.mine.mio.feature.pets.settings.PetSettingsDestination
import com.mine.mio.feature.home.navigation.HomeRoute
import com.mine.mio.feature.memory.SessionMemoryScreen
import com.mine.mio.feature.memory.navigation.MemoryFileEditRoute
import com.mine.mio.feature.memory.navigation.MemoryRoute
import com.mine.mio.feature.memory.navigation.SessionMemoryRoute
import com.mine.mio.feature.userprofile.UserProfileScreen
import com.mine.mio.feature.userprofile.navigation.UserProfileRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun AppNavDisplay(
    backStack: NavBackStack<NavKey>,
    sharedTransitionScope: SharedTransitionScope,
    editorSessions: EditorSessionRegistry,
    deepLinkSessionId: String?,
    onDeepLinkConsumed: () -> Unit,
) {
    // 「缩放转场对」闸门：chat ↔ home 才是缩放对，其余必须完全在场；
    // 全部 5 个写点每处都先写值再动栈，转场首帧才拿到正确判定
    val zoomNav = remember { mutableStateOf(false) }
    // 配置子页首帧兜底快照：配置盒点击瞬间由 chat 侧送入（同一份 effectiveConfig），push 前先写值
    val configFallback = remember { mutableStateOf<Pair<SessionConfigRoute, SessionConfig?>?>(null) }
    val openSessionConfig: (SessionConfigRoute, SessionConfig?) -> Unit = { route, snapshot ->
        configFallback.value = route to snapshot
        backStack.add(route)
    }
    // 详情页首帧兜底快照槽（全局铺开，2026-11-10）：各列表点击先写值再 push，entry 读值送屏
    val automationScope = rememberAutomationScopeNavigation(backStack)
    val slots = remember(automationScope) { DetailSnapshotSlots(automationScope) }
    val navigator: ChatSessionNavigator = koinInject()
    val sessions: SessionRepository = koinInject()
    val navigationScope = rememberCoroutineScope()
    val openSessionAutomation: (String) -> Unit = { sessionId -> backStack.add(AutomationRoute(sessionId)) }
    val openSessionMemory: (String) -> Unit = { sessionId ->
        navigationScope.launch {
            val owner = sessions.resolveMemoryOwner(sessionId) ?: return@launch
            backStack.add(owner.sessionId?.let(::SessionMemoryRoute) ?: MemoryRoute)
        }
    }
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
            // 重建共享要点：编辑会话只在 Entry 真正 Pop 时清理（被遮挡不清理）
            rememberEditorSessionCleanupDecorator(editorSessions),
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
            draftImagePreviewEntry(backStack, slots)
            entry<ChatRoute> {
                ChatZoomPane(
                    visible = chatVisibility(),
                    onMorphActiveChanged = { morphActive = it },
                ) {
                    ProvideGlobalBrowser { browserPane ->
                        DraftImageSourceBridge(backStack, ChatRoute, slots) {
                            ChatScreen(
                                browserPane = browserPane,
                                // 双击居中胶囊 → 主页（chat 不认识别家路由，app 壳接线）
                                onHomeClick = {
                                    if (backStack.none { it == HomeRoute }) {
                                        zoomNav.value = true   // 进 home 属缩放对
                                        backStack.add(HomeRoute)
                                    }
                                },
                                // 配置盒整页路由（chat 家族）+ 会话记忆（memory）
                                onOpenSessionConfig = openSessionConfig,
                                onOpenSessionMemory = openSessionMemory,
                                onOpenSessionAutomation = openSessionAutomation,
                                onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                                onOpenTraceDetail = { sid, record ->
                                    slots.traceRecord.value = sid to record
                                    backStack.add(com.mine.mio.feature.chat.navigation.TraceDetailRoute(sid, record.key))
                                },
                                // 消息「编辑」→ 全屏编辑器（独立路由页，与工作区文件编辑同形态）。
                                // 本页已自行注册编辑源（写口 = 本页 VM），app 只把路由压栈。
                                onPushTextEditorRoute = { sessionId -> backStack.add(TextEditorRoute(sessionId)) },
                            )
                        }
                    }
                }
            }
            // 子代理会话页：与主聊天同一页面壳
            entry<SubagentChatRoute> { key ->
                ProvideGlobalBrowser { browserPane ->
                    DraftImageSourceBridge(backStack, key, slots) {
                        SubagentChatScreen(
                            subagentId = key.subagentId,
                            browserPane = browserPane,
                            onBack = { backStack.removeLastOrNull() },
                            onHomeClick = {
                                if (backStack.none { it == HomeRoute }) {
                                    zoomNav.value = true
                                    backStack.add(HomeRoute)
                                }
                            },
                            onOpenSessionConfig = openSessionConfig,
                            onOpenSessionMemory = openSessionMemory,
                            onOpenSessionAutomation = openSessionAutomation,
                            onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                            onOpenTraceDetail = { sid, record ->
                                slots.traceRecord.value = sid to record
                                backStack.add(com.mine.mio.feature.chat.navigation.TraceDetailRoute(sid, record.key))
                            },
                        )
                    }
                }
            }
            entry<com.mine.mio.feature.chat.navigation.TraceDetailRoute> { key ->
                val snap = slots.traceRecord.value?.takeIf { it.first == key.sessionId && it.second.key == key.recordKey }?.second
                com.mine.mio.feature.chat.history.TraceDetailScreen(
                    sessionId = key.sessionId,
                    recordKey = key.recordKey,
                    fallback = snap,
                    onBack = { backStack.removeLastOrNull() },
                )
            }
            entry<SessionConfigRoute> { key ->
                com.mine.mio.feature.chat.SessionConfigScreen(
                    route = key,
                    toolsContent = rememberSessionToolsSlot(key.owner),
                    resourceBindings = rememberSessionResourceBindingsSlot(key.owner),
                    fallbackConfig = configFallback.value?.takeIf { it.first == key }?.second,
                    onBack = { if (backStack.lastOrNull() == key) backStack.removeLastOrNull() },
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
                )
            }
            entry<UserProfileRoute> {
                SharedTransitionBridge {
                    UserProfileScreen(onBack = { backStack.removeLastOrNull() })
                }
            }
            entry<HomeRoute> {
                val openPetPage: (NavKey) -> Unit = { destination ->
                    if (backStack.lastOrNull() == HomeRoute) {
                        zoomNav.value = false
                        backStack.add(destination)
                    }
                }
                // home 缩放/淡入由 HomeZoomPane 自理，仅 chat ↔ home 演缩放；
                // SharedTransitionBridge 服务设置页签用户头 ↔ 资料页飞行，对缩放编排零干扰
                HomeZoomPane(visible = homeVisibility(zoomNav.value)) {
                    SharedTransitionBridge {
                        HomeScreen(
                            petsSlot = { inset, tabVisible ->
                                PetsRoute(
                                    inset, tabVisible,
                                    onModels = { openPetPage(PetModelsDestination) },
                                    onConfig = { openPetPage(PetSettingsDestination()) },
                                )
                            },
                            creationSlot = { inset -> CreationHomeSlot(inset) { key -> zoomNav.value = false; backStack.add(key) } },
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
            entry<PetModelsDestination> { PetModelsRoute { backStack.removeLastOrNull() } }
            entry<PetSettingsDestination> { PetConfigRoute { backStack.removeLastOrNull() } }
            // 设置家族 + 助手全家族 + 酒馆三件套装配见同包独立文件
            settingsEntries(backStack, slots, editorSessions)
            assistantEntries(backStack, slots)
            tavernEntries(backStack, slots)
        },
    )
    // 转场空窗手势拦截：必须放 NavDisplay 之后（OnBackPressedDispatcher LIFO，后注册先拿手势）；
    // morph 窗口内抢到手势即消费，松手过线按 onBack 同款协议 pop，取消则 morph 继续播完
    PredictiveBackHandler(enabled = morphActive) { progress ->
        try {
            // 完整消费手势流，空流收口时保留当前页面。
            var receivedEvent = false
            progress.collect { receivedEvent = true }
            if (receivedEvent && backStack.size > 1) {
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
    BackHandler(enabled = ProbeGate.BACK_GESTURE_PROBE_ON) {
        MineLog.w("BackProbe", "system back arrived: dispatch chain alive (probe consumed)")
        if (backStack.size > 1) {
            zoomNav.value = backStack.last() is HomeRoute
            backStack.removeLastOrNull()
        }
    }
}
