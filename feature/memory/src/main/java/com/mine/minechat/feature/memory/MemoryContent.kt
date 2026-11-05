package com.mine.minechat.feature.memory

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.MemoryTabBody

// 记忆页内容本体（三级薄壳共用）：组件只认数据 + 回调，标题/文案由薄壳定。
// 列表 = 可拖拽排序的常驻池；行尾 Switch = 常驻注入开关。
// 数据按 animatedTab 寻址（页签切换动效的两份副本各拿各的），禁止按「当前页签」取数。
@Composable
internal fun AssistantMemoryContent(
    title: String,
    // 两栏各自的展示列表（池序）——动画期间按 animatedTab 取对应那一份
    shown: Map<MemoryCategory, List<MemoryFile>>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    // 沉淀钮描述（薄壳定域语义）
    organizeLabel: String,
    onShowHistory: () -> Unit = {},
    onTogglePin: (file: MemoryFile, pinned: Boolean) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDragFinished: () -> Unit,
) {
    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.assistant_memory_tab_view),
            stringResource(R.string.assistant_memory_tab_comprehensive),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        horizontalPadding = true,
        // 顶栏只留「新建」；历史/手动沉淀挪到底部两圆
        topBarActions = {
            IconButton(onClick = onAddFile) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
        bottomBarLeading = {
            SegmentTabAction(
                icon = AppIcons.History,
                contentDescription = stringResource(R.string.memory_history_title),
                onClick = onShowHistory,
            )
        },
        bottomBarTrailing = {
            SegmentTabAction(
                icon = AppIcons.Refresh,
                contentDescription = organizeLabel,
                onClick = onOrganize,
            )
        },
    ) { animatedTab ->
        // 这一份副本自己的栏：离场副本拿旧字号、进场副本拿新字号（骨架契约）
        val category = memoryCategoryOfTab(animatedTab)
        MemoryTabBody(
            shown = shown[category].orEmpty(),
            onFileClick = onFileClick,
            onTogglePin = onTogglePin,
            onMove = onMove,
            onDragFinished = onDragFinished,
        )
    }
}
