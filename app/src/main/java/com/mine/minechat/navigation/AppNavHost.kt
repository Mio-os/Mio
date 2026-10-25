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
import com.mine.minechat.feature.assistant.navigation.AssistantThinkingRoute
import com.mine.minechat.feature.assistant.navigation.AssistantTavernBindingRoute
import com.mine.minechat.feature.chat.ChatScreen
import com.mine.minechat.feature.chat.SubagentChatScreen
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.chat.navigation.ChatRoute
import com.mine.minechat.feature.chat.navigation.SubagentChatRoute
import com.mine.minechat.feature.home.HomeScreen
import com.mine.minechat.feature.home.navigation.HomeRoute
import com.mine.minechat.feature.tools.navigation.AssistantLocalToolsRoute
import com.mine.minechat.feature.tools.navigation.AssistantMcpToolsRoute
import com.mine.minechat.feature.tools.navigation.SessionLocalToolsRoute
import com.mine.minechat.feature.tools.navigation.SessionMcpToolsRoute
import com.mine.minechat.feature.memory.navigation.SessionMemoryRoute
import com.mine.minechat.feature.userprofile.UserProfileScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.last
import com.mine.minechat.feature.userprofile.navigation.UserProfileRoute
import org.koin.compose.koinInject

/**
 * 应用导航壳：SharedTransitionLayout 提供共享元素全局作用域 + [AppNavDisplay] 装配。
 * 体量大的三组装配拆到同包独立文件（300 行硬上限）：[settingsEntries]（设置家族）、
 * [assistantEntries]（助手全家族）与 [tavernEntries]（全局酒馆三件套）。
 *
 * 共享元素转场基建（2026-09-21 起仅服务用户资料页的头像/名称飞行——源端 2026-09-24 自
 * chat 抽屉 UserBar 迁至 home 设置页签顶部用户头；home 自身进出已拆飞行改缩放）：
 * 全局 scope 一路经 [LocalSharedTransitionScope] 下发 feature 页面（designsystem SharedTransitions
 * 桥），一路交给 NavDisplay 的 sharedTransitionScope 参数（nav3 用它包 entry 级跨场景共享；
 * 各路由 contentKey 不同 → 普通页面切换时惰性）；页面级 AnimatedVisibilityScope 由
 * [assistantEntries] 的 SharedTransitionBridge 按 entry 注入。
 *
 * 主页缩放转场基建（2026-09-21 用户拍板；2026-09-22 改真换页）：home 是 nav3 一等路由页，
 * 进出走 [NavTransitions.HomePush] / [HomePop] 零视觉时长载体；缩放/淡入由两页各自的
 * graphicsLayer 演（[ChatZoomPane] / [HomeZoomPane]，进度取 nav3 每内容子转场）；锚点经
 * [LocalHomeZoomAnchor] 由 chat 输入栏胶囊上报（chat 写、app 壳读，跨 feature 互不依赖）。
 *
 * 缩放对闸门（2026-09-23 用户拍板「setting 归 home」）：**只有 chat ↔ home 这一对是缩放对**，
 * home ↔ 设置子页走普通左右滑动——由本文件的 `zoomNav` 把 home 容器切到 [fullVisibility]。
 * 与旧版的唯一区别是**写点从「每个触碰 home 的导航各一处」收敛到 5 处**：chat 的 onHomeClick、
 * home 的 onPlusClick、NavDisplay 的 onBack（按栈顶判定）、settingsSlot 里那个统一的推栈函数
 * ——家的 13 个设置入口全部经它出手，故只需写一次、将来新增入口自动正确；以及通知深链的落页
 * pop 循环（[AppNavDisplay] 内，2026-09-25 Phase 2）。
 * 伴生改动：聊天页抽屉那颗「进设置」齿轮连同 `onSettingsClick` 一路摘除；设置主页已**降为 home 的
 * 一个页签**（[com.mine.minechat.feature.home.HomeTab]），由 [HomeSettingsSlot] 注入 home 容器。
 *
 * 通知深链（2026-09-25 Phase 2）：[deepLinkSessionId] 由 MainActivity 从 `minechat://chat/{sid}` 解出，
 * 本壳负责**先落聊天页再选中该会话**（见 [AppNavDisplay] 内的消费效应）。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppNavHost(
    deepLinkSessionId: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
) {
    val backStack = rememberNavBackStack(ChatRoute)
    // 锚点基建：chat 胶囊上报，两层消费（进度已由 nav3 子转场提供，不再需要共享进度对象）
    val homeAnchor = remember { HomeZoomAnchor() }
    // 转场会露出下层背景：必须铺一层不透明的页面底色，否则露出白色 window 背景
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer),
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

/** NavDisplay 本体：转场参数 + entryProvider 组装各 feature 路由 ↔ Screen */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AppNavDisplay(
    backStack: NavBackStack<NavKey>,
    sharedTransitionScope: SharedTransitionScope,
    deepLinkSessionId: String?,
    onDeepLinkConsumed: () -> Unit,
) {
    // 「缩放转场对」闸门（2026-09-23，setting 归 home）：chat ↔ home 才是缩放对，
    // home ↔ 设置子页是**普通左右滑动**。home 的缩放容器只在这一对里自演缩放，其余情况必须
    // 完全在场——否则离场时会叠上 0.72 收缩（见 [fullVisibility] 的双缩放说明）。
    // 全部写点（5 处，协议见类 KDoc）：chat 的 onHomeClick、home 的 onPlusClick、下方 onBack、
    // settingsSlot 里那个统一推栈函数，以及通知深链的落页 pop 循环。**每处都先写值再动栈**，
    // 转场首帧才拿到正确判定。
    val zoomNav = remember { mutableStateOf(false) }
    val navigator: ChatSessionNavigator = koinInject()
    // morph 进行中信号（ChatZoomPane 的在场度 ∈ 开区间上报，HomeZoom.kt）：转场窗口内启用
    // 下方（NavDisplay 之后注册，见其注释）PredictiveBackHandler 抢手势消费。
    var morphActive by remember { mutableStateOf(false) }
    // 通知深链消费（Phase 2）：先落聊天页，再让导航器选中目标会话（会话不存在则静默忽略）。
    // pop 循环复用 :onBack 的缩放对规则（pop 掉 home 本身才算一对）——这是该协议的第 5 个写点，
    // 同样「先写闸门再动栈」。消费即回调置空，幂等：重复通知点击按新值重新触发。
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
        // 守卫（2026-09-21 崩溃根治之一）：NavDisplay 本体有 require(backStack.isNotEmpty())，
        // 栈只剩启动页时绝不 pop——盲 pop 清空回退栈即崩
        // 闸门：pop 掉 home 本身（回聊天）属缩放对，pop 其它页（设置子页）不属。
        // 系统返回是**唯一**同时覆盖 true/false 的写点，故即使子页自带的返回箭头绕过了这里
        // （各子页顶栏直接 pop），标志位也早在「进子页」时就被推栈函数压成 false 了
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
            // 栈顶门控（2026-10-16 手势被吞根治）：转场期间旧页的 BackHandler 立即失效，
            // 返回手势落回本组件的 onBack 正常 pop（见 NavForegroundDecorator KDoc）
            rememberForegroundNavEntryDecorator(backStack),
        ),
        // 真换页后 home 走 SinglePane（原 OverlayScene 策略已删——它是 2026-09-22 崩溃
        // 「Key HomeRoute was used multiple times」的根因：同一条路由又被当覆盖层渲染）
        sceneStrategies = remember { listOf(SinglePaneSceneStrategy<NavKey>()) },
        // 转场分流：chat ↔ home 只走零视觉时长载体（视觉唯一一支 = 两页各自的缩放，见 HomeZoom.kt）；
        // 其余页面照旧。时长必须显式给——nav3 默认 700ms 会拖长时序、进度与 fraction 错轴。
        transitionSpec = {
            when {
                initialState.key == ChatContentKey && targetState.key == HomeContentKey -> NavTransitions.HomePush
                backStack.size == 1 -> NavTransitions.Fade
                else -> {
                    // 哨兵（2026-10-14 事故教训）：闸门说这该是缩放对却落到 Push = contentKey
                    // 公式又被库换了（nav3 升级）——喊出来，禁止再「静默换转场」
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
                        // 双击居中胶囊 → 主页（红线：chat 不认识别家路由，app 壳接线）。
                        // 「回来一律落主页页签」白送：home 被 pop 出栈时其页签状态随之丢弃
                        onHomeClick = {
                            if (backStack.none { it == HomeRoute }) {
                                zoomNav.value = true   // 进 home 属缩放对
                                backStack.add(HomeRoute)
                            }
                        },
                        // 配置栏跳转 → 助手家族路由（绑定页 = PromptModeSheet 内的出厂值路标入口），红线：chat 不认识别家路由。
                        // #54：工具/MCP 两胶囊改跳**会话版**工具页（读写本会话 config 快照）；旧「思考详细」入口已整链拔除
                        onTavernBindingClick = { id -> backStack.add(AssistantTavernBindingRoute(id)) },
                        onLocalToolsClick = { backStack.add(SessionLocalToolsRoute) },
                        onMcpClick = { backStack.add(SessionMcpToolsRoute) },
                        onOpenSessionMemory = { backStack.add(SessionMemoryRoute) },
                        onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                    )
                }
            }
            // 子代理会话页：与主聊天同一页面壳（入口不同，页面不再另建顶栏/模型按钮）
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
                    onTavernBindingClick = { id -> backStack.add(AssistantTavernBindingRoute(id)) },
                    onLocalToolsClick = { backStack.add(SessionLocalToolsRoute) },
                    onMcpClick = { backStack.add(SessionMcpToolsRoute) },
                    onOpenSessionMemory = { backStack.add(SessionMemoryRoute) },
                    onOpenSubagent = { id -> backStack.add(SubagentChatRoute(id)) },
                )
            }
            entry<UserProfileRoute> {
                SharedTransitionBridge {
                    UserProfileScreen(onBack = { backStack.removeLastOrNull() })
                }
            }
            entry<HomeRoute> {
                // home 是 nav3 一等路由页（OverlayScene 策略已删）：缩放/淡入由 HomeZoomPane
                // 按本页在场度自理；**仅 chat ↔ home 这一对演缩放**，推/收设置子页时闸门为
                // false ⇒ 本页以完全在场参与左右滑动。
                // SharedTransitionBridge（2026-09-24 自 chat entry 迁入）：设置页签顶部用户头
                // 是资料页转场的源端（头像/名称配对飞行）——桥只是 CompositionLocalProvider，
                // chat↔home 缩放转场期间两端无同 key 元素，对缩放编排零干扰
                HomeZoomPane(visible = homeVisibility(zoomNav.value)) {
                    SharedTransitionBridge {
                        HomeScreen(
                            // 设置主页**降为 home 的一个页签**（2026-09-23 用户拍板第二步）：
                            // 页面实现在 feature/settings，feature/home 不认识它（禁止 feature 间互依赖）
                            // ⇒ 由 app 壳注入。本行是两侧唯一接线点。
                            // 传进去的不是 backStack 而是**统一推栈函数**：home 出子页 = 非缩放对，
                            // 13 个入口全经此处出手 ⇒ 闸门只需写一次（协议见类 KDoc）
                            settingsSlot = { bottomOverlayInset ->
                                HomeSettingsSlot(
                                    pushSubPage = { key ->
                                        zoomNav.value = false
                                        backStack.add(key)
                                    },
                                    // 2026-10-19 ③悬浮：底栏总高传给设置页签垫滚动末端内衬（内容全出血从栏底滚过）
                                    bottomOverlayInset = bottomOverlayInset,
                                )
                            },
                            // 点 + = 镜像出场回聊天页。双守卫（2026-09-21 崩溃「NavDisplay backstack
                            // cannot be empty」根治之二）：栈顶=home 且深度安全才 pop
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
            // 设置家族 + 助手全家族 + 全局酒馆三件套（预设 / 世界书 / 正则）装配见同包独立文件
            settingsEntries(backStack)
            assistantEntries(backStack)
            tavernEntries(backStack)
        },
    )
    // ⭐ 转场空窗手势拦截（2026-10-23，真机日志定罪两连后定稿）：**必须放在 NavDisplay 之后**——
    // OnBackPressedDispatcher 是 LIFO（后注册 = 栈顶 = 先拿手势），放前面会被 NavDisplay 内部的
    // navigation-event callback 抢走（诊断版二实锤：handler 零调用 + nav3 转场中断态评估落
    // NavTransitions.Pop 左右滑动——「向左」真身是自家 Pop 载体）。morph 窗口内抢到手势即消费：
    // nav3 不预演（不评估 spec ⇒ 不落 Pop）、系统预览不播（有消费者）；松手过线 = onBack 同款
    // 协议（先写闸门再动栈，morph 自中断位置反向续播）；手势取消 = 无事（morph 继续播完）。
    // 窗外恒 false，nav3 正常接管（转场完成后手势 = 纯 morph，已验证）。
    PredictiveBackHandler(enabled = morphActive) { progress ->
        try {
            progress.last()
            if (backStack.size > 1) {
                zoomNav.value = backStack.last() is HomeRoute
                backStack.removeLastOrNull()
            }
        } catch (e: CancellationException) {
            throw e
        }
    }
}

// chat ↔ home 的键定义（contentKey 同源取法）与 pop 载体分流（homePopTo + 哨兵）拆至 NavContentKeys.kt
//（2026-10-23 守 300 硬门）；transitionSpec / popTransitionSpec 判定与哨兵口径不变。
