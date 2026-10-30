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

/**
 * 记忆页内容本体（#55 提升 internal：三级薄壳共用——助手/会话页喂各自 VM 的产物，
 * 标题/文案由薄壳定；组件只认数据 + 回调，同 #54 工具页纪律）。
 *
 * 列表 = **可拖拽排序的常驻池序**（每栏已按「常驻在前按 sortOrder / 非常驻在后按名」排好）：
 * 整卡长按即拖拽（同提供商页先例），拖拽结束一次性写回 sortOrder。
 * 行尾 Switch = 常驻注入开关（进 `{{memory_*}}`/`{{profile_*}}` 池）。
 *
 * **数据按 [animatedTab] 寻址，禁止再按「当前页签」取数**：
 * 骨架的页签切换 = `AnimatedContent` 同时跑两份内容，离场副本拿旧字号、进场副本拿新字号。
 * 若两份都读恒等于 [tab] 的单投影，离场那一页会在点击瞬间被换成新页签的数据——
 * 左→右时气泡原地蒸发、右→左时气泡原地冒出，然后才滑一段空动画（正是与手机翻屏的差别所在）。
 *
 * 自 AssistantMemoryScreen 拆出（守 Screen 200 行软门；内容本体与薄壳分离，同 #54 纪律）。
 */
@Composable
internal fun AssistantMemoryContent(
    title: String,
    /** **两栏各自的展示列表**（池序）——动画期间按 [animatedTab] 取对应那一份（数据必须按页签可寻址）。 */
    shown: Map<MemoryCategory, List<MemoryFile>>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onAddFile: () -> Unit,
    onOrganize: () -> Unit,
    /** 沉淀钮描述（薄壳定域语义：助手「沉淀角色记忆」/ 会话「立即沉淀本会话」）。 */
    organizeLabel: String,
    onShowHistory: () -> Unit = {},
    // 2026-10-29 收紧为必传：身体去静态分支后整页恒拖拽（会话弹窗已抽离自带渲染）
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
        // 横拖翻页：记忆页只有可拖拽列表卡（拖拽是**长按纵向**，与横向 Pager 不冲突）
        // 与弹窗，**content 内无框内可滚输入框**（文件编辑是独立整页，不在 Pager 里）。
        swipeable = true,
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
