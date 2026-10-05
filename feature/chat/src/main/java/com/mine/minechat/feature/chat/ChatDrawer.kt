package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.component.AssistantSwitcher
import com.mine.minechat.feature.chat.component.DayNightClock
import com.mine.minechat.feature.chat.component.SessionDrawerList
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * 聊天页侧边栏：顶部助手切换器（下拉）→ 会话列表（置顶 / 时间分区，可滚动）→ 底部
 * 多选操作栏（多选态）/ 昼夜时钟卡（常态）。
 * **本栏不再有设置入口**（2026-09-23 用户明令删除那颗齿轮）：setting 归 home，设置唯一入口
 * 改为 home 底栏「设置」槽。旧底部 UserBar（资料页唯一入口）2026-09-24 移植出去——
 * 迁至 home 设置页签顶部的用户头（feature/settings 的 SettingsUserHeader，跨模块故只作文字提及），
 * 腾出的常态底部同日换上昼夜时钟卡（[DayNightClock]，自 design/demo/time.html 主卡片移植）。
 * [active] = 抽屉开启（宿主传入 drawerState.isOpen）：抽屉关闭时面板仍保持合成，
 * 时钟的 15s tick 与呼吸动画靠它冻结防空转。
 * 助手与会话从仓库（AssistantRepository / SessionRepository）读取，选中态走 ChatSelection。
 * 多选态（multiSelectMode / selectedIds）提升到此层，因为它同时决定顶部「已选择 N + 叉」、
 * 中部「列表勾选」、底部「置顶 / 删除」三处形态。
 * 2026-09-26 ④ B批拆包：顶部槽拆 [DrawerHeaderSlot]、底部多选操作栏（含按需求值 + 落库）拆
 * [DrawerMultiSelectFooter]；主件只留收集 + 多选态 + 骨架编排（有效 99 → ~55）。
 */
@Composable
fun ChatDrawer(
    active: Boolean,
    onSessionClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selection = koinInject<ChatSelection>()
    val assistantRepo = koinInject<AssistantRepository>()
    val drawerViewModel: ChatDrawerViewModel = koinViewModel()
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentAssistantId by selection.currentAssistantId.collectAsStateWithLifecycle()
    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    // 会话列表（含分区头）已由 ChatDrawerViewModel 上提分组，items 原样转交列表渲染
    val items by drawerViewModel.items.collectAsStateWithLifecycle(initialValue = emptyList())

    val currentAssistant = assistants.find { it.id == currentAssistantId }

    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }

    Surface(
        modifier = modifier.fillMaxWidth(0.8f).fillMaxHeight(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = ChatDimens.drawerElevation,
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            DrawerHeaderSlot(
                multiSelectMode = multiSelectMode,
                selectedCount = selectedIds.size,
                onExitMultiSelect = { multiSelectMode = false; selectedIds = emptySet() },
                assistants = assistants,
                current = currentAssistant,
            )
            SessionDrawerList(
                items = items,
                selectedSessionId = selectedSessionId,
                multiSelectMode = multiSelectMode,
                selectedIds = selectedIds,
                onToggleSelect = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
                onEnterMultiSelect = { id -> multiSelectMode = true; selectedIds = setOf(id) },
                onSessionClick = onSessionClick,
                // 滚动位置寄存 + 落盘：组合期读一次普通字段作初值（初值来自 SP，见 ChatDrawerViewModel），
                // 滚动经 onDrawerScrolled 回写（字段同步更新 + 400ms 尾随去抖落盘），不回灌重组
                scrollIndex = drawerViewModel.drawerScrollIndex,
                scrollOffset = drawerViewModel.drawerScrollOffset,
                onScrolled = drawerViewModel::onDrawerScrolled,
                modifier = Modifier.weight(1f),
            )
            if (multiSelectMode) {
                DrawerMultiSelectFooter(
                    items = items,
                    selectedIds = selectedIds,
                    selectedSessionId = selectedSessionId,
                    onExit = { multiSelectMode = false; selectedIds = emptySet() },
                )
            } else {
                // 常态底部 = 昼夜时钟卡（2026-09-24 顶替迁出的 UserBar；同日用户拍板：占满抽屉宽、
                // 左右与底部严丝合缝零外距、只上两角圆）；active 门控 tick/呼吸动画。
                // navigationBarsPadding（2026-09-25）：App 是 enableEdgeToEdge，卡贴物理底边会被
                // 系统导航条压住数字行——与 ComposerBar 同款防护，抬到可用区底边（贴底语义随之
                // 从「物理底边」改判「可用区底边」，导航条下方露抽屉 Surface 底色）
                DayNightClock(active = active, modifier = Modifier.navigationBarsPadding())
            }
        }
    }
}

/**
 * 抽屉顶部槽（2026-09-26 ④ B批拆包自 [ChatDrawer]）：多选态 = 「已选择 N + 叉」，常态 = 助手切换器。
 * selection 注入下沉本件（onSelect = selection::selectAssistant），语义与原主件分支逐字一致。
 */
@Composable
private fun DrawerHeaderSlot(
    multiSelectMode: Boolean,
    selectedCount: Int,
    onExitMultiSelect: () -> Unit,
    assistants: List<Assistant>,
    current: Assistant?,
) {
    val selection = koinInject<ChatSelection>()
    if (multiSelectMode) {
        MultiSelectHeader(
            count = selectedCount,
            onExit = onExitMultiSelect,
        )
    } else {
        AssistantSwitcher(
            assistants = assistants,
            current = current,
            onSelect = selection::selectAssistant,
        )
    }
}

/**
 * 抽屉底部多选操作栏（2026-09-26 ④ B批拆包自 [ChatDrawer]）：置顶语义按需求值 + 置顶 / 删除落库
 * （scope/sessionRepo/selection 注入下沉本件；仅多选分支合成 = 原「按需求值」护栏由构造保证）。
 *
 * 底部「置顶 / 取消置顶」动态语义：全选中都置顶 → 取消置顶；含任一未置顶 → 置顶（已置顶点击不变由 SQL 保证）。
 * 2026-09-25 收口：原先无条件 `items.filterIsInstance{}.map{}` 提取全部会话 + 每次重组再 filter 一遍，
 * 每次 items 发射（每次生成完成 / 删消息 touch）都跑 O(全部会话) 并分配新 List；
 * 而这两个值**只在多选态被消费** ⇒ 非多选态纯浪费，改为按需求值。
 *
 * 2026-09-25 修「多选删不掉」：selectedIds 是可变快照态，launch 的协程体
 * 经 AndroidUiDispatcher 调度、**晚于**同步执行的 [onExit]（其内清空 selectedIds）
 * 才跑——协程里再读 selectedIds 恒为空集，delete(emptyList()) 被仓库静默
 * 早退吞掉。故必须在 launch 之前同步快照 ids/allPinned，协程只用快照。
 */
@Composable
private fun DrawerMultiSelectFooter(
    items: List<SessionListItem>,
    selectedIds: Set<String>,
    selectedSessionId: String?,
    onExit: () -> Unit,
) {
    val selection = koinInject<ChatSelection>()
    val sessionRepo = koinInject<SessionRepository>()
    val scope = rememberCoroutineScope()
    val selectedSessions =
        items.filterIsInstance<SessionListItem.Item>().map { it.session }.filter { it.id in selectedIds }
    val allPinned = selectedSessions.isNotEmpty() && selectedSessions.all { it.pinned }
    val pinLabel = stringResource(if (allPinned) R.string.drawer_unpin else R.string.drawer_pin)
    MultiSelectActions(
        pinLabel = pinLabel,
        enabled = selectedIds.isNotEmpty(),
        onPin = {
            val ids = selectedIds.toList()
            val pin = !allPinned
            scope.launch { sessionRepo.setPinned(ids, pin) }
            onExit()
        },
        onDelete = {
            val ids = selectedIds.toList()
            val currentSid = selectedSessionId
            scope.launch {
                sessionRepo.delete(ids)
                // 选中会话在被删之列 → 清选中回「新聊天」（FK 级联已带走其消息）
                if (currentSid != null && currentSid in ids) selection.clearSession()
            }
            onExit()
        },
    )
}

/** 顶部多选标题栏：已选择 N 个会话 + 右侧叉号退出多选。 */
@Composable
private fun MultiSelectHeader(
    count: Int,
    onExit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(ChatDimens.drawerItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.drawer_selected_count, count),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onExit) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.drawer_exit_multi_select),
            )
        }
    }
}

/** 底部多选操作栏：置顶 / 取消置顶 + 删除（删除走 error 色）。 */
@Composable
private fun MultiSelectActions(
    pinLabel: String,
    enabled: Boolean,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(ChatDimens.drawerItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onPin, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(text = pinLabel, color = MaterialTheme.colorScheme.primary)
        }
        TextButton(onClick = onDelete, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.drawer_delete), color = MaterialTheme.colorScheme.error)
        }
    }
}
