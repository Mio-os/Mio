package com.mine.mio.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import kotlinx.coroutines.flow.collect
import org.koin.compose.koinInject
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.session.resolveMemoryOwner
import kotlinx.coroutines.flow.first
import com.mine.mio.core.editor.source.EditorSessionRegistry
import com.mine.mio.core.model.log.MineLog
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
import com.mine.mio.feature.memory.navigation.MemoryRoute
import com.mine.mio.feature.memory.navigation.WorkspaceMemoryRoute
import com.mine.mio.feature.userprofile.UserProfileScreen
import com.mine.mio.feature.userprofile.navigation.UserProfileRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    val api: MioApi = koinInject()
    val navigator: ChatSessionNavigator = koinInject()
    val sessions = api.chat.sessions
    val selection: ChatSelection = koinInject()
    val memoryNavJob = remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(selection, slots, configFallback) {
        var lastNodeId = selection.activeNodeId.value
        selection.activeNodeId.collect { nodeId ->
            if (nodeId != lastNodeId) {
                lastNodeId = nodeId
                memoryNavJob.value?.cancel()
                memoryNavJob.value = null
                slots.clearForNodeSwitch()
                configFallback.value = null
                backStack.removeAll { it is SubagentChatRoute }
            }
        }
    }
    val workspaces = api.assets.workspaces
    val navigationScope = rememberCoroutineScope()
    val openSessionAutomation: (String) -> Unit = { sessionId -> backStack.add(AutomationRoute(sessionId)) }
    val openSessionMemory: (String) -> Unit = { sessionId ->
        if (memoryNavJob.value?.isActive != true) {
            val startNodeId = selection.activeNodeId.value
            val startTop = backStack.lastOrNull()
            memoryNavJob.value = navigationScope.launch {
                val owner = if (sessionId.isBlank()) {
                    null
                } else {
                    try {
                        sessions.resolveMemoryOwner(sessionId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w("AppNav", "解析会话记忆归属失败: $sessionId", e)
                        null
                    }
                }
                val workspaceId = owner?.workspaceId?.takeIf { it.isNotBlank() }
                    ?: selection.currentWorkspaceId.value.takeIf { it.isNotBlank() }
                    ?: try {
                        workspaces.workspaces.first().firstOrNull()?.id
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w("AppNav", "读取默认工作区失败", e)
                        null
                    }
                    ?: "default"
                val target = WorkspaceMemoryRoute(workspaceId)
                if (
                    selection.activeNodeId.value == startNodeId &&
                    backStack.lastOrNull() == startTop &&
                    backStack.lastOrNull() != target
                ) {
                    backStack.add(target)
                }
            }
        }
    }
    // morph 进行中信号：转场窗口内启用下方 PredictiveBackHandler 抢手势消费
    var morphActive by remember { mutableStateOf(false) }
    val motionTokens = LocalMioStyleKit.current.tokens.motion
    val reducedMotion = LocalReducedMotion.current
    val activeTransitions = remember(motionTokens, reducedMotion) {
        NavTransitions.resolve(motionTokens, reducedMotion)
    }
    val activeHomePush = remember(motionTokens, reducedMotion) {
        NavTransitions.homePushFor(motionTokens, reducedMotion)
    }
    val activeHomePop = remember(motionTokens, reducedMotion) {
        NavTransitions.homePopFor(motionTokens, reducedMotion)
    }
    val currentTransitions by rememberUpdatedState(activeTransitions)
    val currentHomePush by rememberUpdatedState(activeHomePush)
    val currentHomePop by rememberUpdatedState(activeHomePop)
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
        // 转场分流：按当前风格包动效范式与系统减动效动态解析；Instant/减动效严格零动画直切
        transitionSpec = {
            when {
                initialState.key == ChatContentKey && targetState.key == HomeContentKey -> currentHomePush
                backStack.size == 1 -> currentTransitions.fade
                else -> {
                    // 哨兵：闸门说是缩放对却落到 Push = contentKey 公式被库换了，喊出来
                    if (zoomNav.value) MineLog.w("AppNav", "缩放对判定失效：${targetState.key} ≠ ${HomeContentKey}（nav3 换 contentKey 公式？修 AppNavHost 键定义）")
                    currentTransitions.push
                }
            }
        },
        popTransitionSpec = { resolvePopTransition(zoomNav.value, currentTransitions, currentHomePop) },
        predictivePopTransitionSpec = { resolvePopTransition(zoomNav.value, currentTransitions, currentHomePop) },
        entryProvider = entryProvider {
            draftImagePreviewEntry(backStack, slots)
            entry<ChatRoute> {
                // 在 entry 内部实时读取，避免 navigation3 缓存 NavEntry 时热切风格包失步
                val instantCut = isInstantNavCut()
                ChatZoomPane(
                    visible = if (instantCut) fullVisibility() else chatVisibility(),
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
                            onBack = { backStack.popIfTop(key) },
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
                    onBack = { backStack.popIfTop(key) },
                )
            }
            entry<SessionConfigRoute> { key ->
                com.mine.mio.feature.chat.SessionConfigScreen(
                    route = key,
                    toolsContent = rememberSessionToolsSlot(key.owner),
                    resourceBindings = rememberSessionResourceBindingsSlot(key.owner),
                    fallbackConfig = configFallback.value?.takeIf { it.first == key }?.second,
                    onBack = { backStack.popIfTop(key) },
                )
            }
            entry<UserProfileRoute> { key ->
                SharedTransitionBridge {
                    UserProfileScreen(onBack = { backStack.popIfTop(key) })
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
                // 在 entry 内实时读取当前动效范式/减动效，保证热切风格包时即时生效。
                val instantCut = isInstantNavCut()
                HomeZoomPane(visible = homeVisibility(zoomNav.value && !instantCut)) {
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
                                if (backStack.size > 1 && backStack.lastOrNull() == HomeRoute) {
                                    zoomNav.value = true   // 出 home 回聊天 = 缩放对
                                    backStack.popIfTop(HomeRoute)
                                }
                            },
                        )
                    }
                }
            }
            entry<PetModelsDestination> { key -> PetModelsRoute { backStack.popIfTop(key) } }
            entry<PetSettingsDestination> { key -> PetConfigRoute { backStack.popIfTop(key) } }
            // 设置家族 + 助手全家族 + 酒馆三件套装配见同包独立文件
            settingsEntries(backStack, slots, editorSessions)
            assistantEntries(backStack, slots)
            tavernEntries(backStack, slots)
        },
    )
    // 转场空窗手势拦截：必须放 NavDisplay 之后（OnBackPressedDispatcher LIFO，后注册先拿手势）；
    // 仅在 chat ↔ home 缩放对且 morph 播放中拦截，绝不波及设置/提供商等任何子页；
    // 非预测式返回（如 vivo OriginOS / 三键导航）progress 为空流，collect 正常结束即代表确认返回，
    // 唯有手势中途取消才会抛 CancellationException（绝不得用 receivedEvent 吞掉空流返回）。
    val morphInterceptEnabled = morphActive && zoomNav.value &&
        (backStack.lastOrNull() is HomeRoute || backStack.lastOrNull() is ChatRoute)
    PredictiveBackHandler(enabled = morphInterceptEnabled) { progress ->
        try {
            progress.collect {}
            if (backStack.size > 1) {
                zoomNav.value = backStack.last() is HomeRoute
                backStack.removeLastOrNull()
            }
        } catch (e: CancellationException) {
            throw e
        }
    }
}

@Composable
internal fun isInstantNavCut(): Boolean =
    LocalReducedMotion.current || LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
