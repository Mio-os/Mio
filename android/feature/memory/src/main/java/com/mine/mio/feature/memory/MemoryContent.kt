package com.mine.mio.feature.memory

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.feature.memory.component.MemoryExtractionSettingsSheet
import com.mine.mio.feature.memory.component.MemoryFileActionSheet
import com.mine.mio.feature.memory.component.MemoryTabBody
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioIcons

// 记忆页内容本体（三级薄壳共用）：组件只认数据 + 回调，标题/文案由薄壳定。
// 列表 = 可拖拽排序的文件池；行尾三点 → 动作弹层（删除转确认弹窗）；常驻开关已移入编辑页。
// 数据按 animatedTab 寻址（页签切换动效的两份副本各拿各的），禁止按「当前页签」取数。
@Composable
internal fun AssistantMemoryContent(
    title: String,
    // 两栏各自的展示列表（池序）——动画期间按 animatedTab 取对应那一份
    shown: Map<MemoryCategory, List<MemoryFile>>,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onFileClick: (MemoryFile) -> Unit,
    onAddFile: () -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDragFinished: () -> Unit,
    // 删除确认后回薄壳（VM 直删当前绑定域）；三点与两级弹窗状态留在本体（三级共用）
    onDeleteFile: (MemoryFile) -> Unit = {},
    loaded: Boolean = true,
    extractionSettings: MemoryExtractionSettingsUiState? = null,
    onAutoExtractToggle: (Boolean) -> Unit = {},
    onExtractModelSelect: (String) -> Unit = {},
    onExtractPresetSelect: (String) -> Unit = {},
) {
    // 三点动作弹层 / 删除确认弹窗 / 自动提取配置弹层状态留在本体（三级共用）
    var menuFor by remember { mutableStateOf<MemoryFile?>(null) }
    var confirmFor by remember { mutableStateOf<MemoryFile?>(null) }
    var showExtractionSettings by remember { mutableStateOf(false) }

    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.assistant_memory_tab_view),
            stringResource(R.string.assistant_memory_tab_comprehensive),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        topBarActions = {
            val iconPack = LocalMioIconPack.current
            if (extractionSettings != null) {
                MioIconButton(onClick = { showExtractionSettings = true }) {
                    Icon(
                        iconPack.resolve(MioIconKey.SettingsConfig),
                        contentDescription = stringResource(R.string.memory_extract_title),
                        modifier = Modifier.size(MaterialTheme.mioIcons.lg),
                    )
                }
            }
            MioIconButton(onClick = onAddFile) {
                Icon(
                    iconPack.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.memory_tab_add_file),
                    modifier = Modifier.size(MaterialTheme.mioIcons.lg),
                )
            }
        },
    ) { animatedTab ->
        // 这一份副本自己的栏：离场副本拿旧字号、进场副本拿新字号（骨架契约）
        val category = memoryCategoryOfTab(animatedTab)
        MemoryTabBody(
            shown = shown[category].orEmpty(),
            loaded = loaded,
            onFileClick = onFileClick,
            onMove = onMove,
            onDragFinished = onDragFinished,
            onFileMore = { menuFor = it },
        )
    }

    menuFor?.let { target ->
        MemoryFileActionSheet(
            file = target,
            onDelete = {
                confirmFor = target
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
    confirmFor?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_message, target.name),
            onDismiss = { confirmFor = null },
            onConfirm = {
                onDeleteFile(target)
                confirmFor = null
            },
        )
    }
    if (showExtractionSettings && extractionSettings != null) {
        MemoryExtractionSettingsSheet(
            state = extractionSettings,
            onAutoExtractToggle = onAutoExtractToggle,
            onModelSelect = onExtractModelSelect,
            onPresetSelect = onExtractPresetSelect,
            onDismiss = { showExtractionSettings = false },
        )
    }
}
