package com.mine.minechat.feature.memory

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SheetDetailPage
import com.mine.minechat.core.designsystem.component.TabContentTransition
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.component.tabContentTransform
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.CreateFileDialog
import com.mine.minechat.feature.memory.component.MemoryHistoryDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 会话记忆的弹窗内页：形状复刻整页记忆页（药丸页签条 + 两侧动作圆 + 新建），走 SheetDetailPage 壳。
// 由 app 薄壳注入给 feature:chat 的配置弹窗；数据面 = 本会话记忆域。
// 渲染自持：身体 = 本页私有（空态自然高 + 静态卡列 + 私有开关），不与全局/助手共享渲染。
@Composable
fun SessionMemorySheetPage(
    onBack: () -> Unit,
    // 点文件 → 收弹窗并进编辑页（app 壳接线）
    onOpenFile: (sessionId: String, name: String, category: MemoryCategory) -> Unit,
    viewModel: ScopedMemoryViewModel = koinViewModel(),
) {
    val selection: ChatSelection = koinInject()
    val sessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { sessionId?.let { viewModel.bind(com.mine.minechat.core.model.MemoryScope.session(it)) } }

    val shownByCategory by viewModel.shownByCategory.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.consolidationStatus.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(message) {
        message?.let { snackbarState.show(it); viewModel.consumeMessage() }
    }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var showHistoryDialog by rememberSaveable { mutableStateOf(false) }
    val sid = sessionId

    SheetDetailPage(
        title = stringResource(R.string.memory_title_session),
        onBack = onBack,
        // 记忆正文 = 静态卡列：滚动与页脚避让全由壳负责；拖拽排序在此退役（LazyColumn 量不出自然高）。
        actions = {
            IconButton(onClick = { showCreateDialog = true }) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
            }
        },
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
            ) {
                SegmentTabAction(
                    icon = AppIcons.History,
                    contentDescription = stringResource(R.string.memory_history_title),
                    onClick = { showHistoryDialog = true },
                )
                SegmentTabRow(
                    tabs = listOf(
                        stringResource(R.string.assistant_memory_tab_view),
                        stringResource(R.string.assistant_memory_tab_comprehensive),
                    ),
                    selected = tab,
                    onSelect = viewModel::onTabSelect,
                    modifier = Modifier.weight(1f),
                )
                SegmentTabAction(
                    icon = AppIcons.Refresh,
                    contentDescription = stringResource(R.string.session_memory_organize),
                    onClick = viewModel::organize,
                )
            }
        },
    ) {
        // 页签副本 wrap-content（禁 fillMaxSize/weight）：壳量的是内容自然高，居中与高限全由壳兜。
        AnimatedContent(
            targetState = tab,
            transitionSpec = { tabContentTransform(TabContentTransition.Slide) },
            contentAlignment = Alignment.TopStart,
            label = "sessionMemoryTab",
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds(),
        ) { animatedTab ->
            val category = memoryCategoryOfTab(animatedTab)
            SessionMemoryBody(
                shown = shownByCategory[category].orEmpty(),
                onFileClick = { file -> sid?.let { onOpenFile(it, file.name, file.category) } },
                onTogglePin = viewModel::setPinned,
            )
        }
    }

    if (showCreateDialog) {
        CreateFileDialog(
            label = stringResource(
                if (tab == 0) R.string.assistant_memory_create_label_view
                else R.string.assistant_memory_create_label_comprehensive,
            ),
            onConfirm = { name ->
                viewModel.createFile(name)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    if (showHistoryDialog) {
        MemoryHistoryDialog(
            status = status,
            runs = runs,
            onClear = viewModel::clearHistory,
            onDismiss = { showHistoryDialog = false },
        )
    }
}

// 会话记忆身体（本页私有）：空态 = 文字自然高（居中交壳）；非空 = 静态卡列（无拖拽）。
@Composable
private fun SessionMemoryBody(
    shown: List<MemoryFile>,
    onFileClick: (file: MemoryFile) -> Unit,
    onTogglePin: (file: MemoryFile, pinned: Boolean) -> Unit,
) {
    if (shown.isEmpty()) {
        Text(
            text = stringResource(R.string.memory_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Dimens.spacingM, bottom = Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            shown.forEach { file ->
                EntityCard(
                    title = file.name,
                    subtitle = file.description.ifBlank { null },
                    onClick = { onFileClick(file) },
                    trailing = { SessionPinSwitch(file = file, onToggle = onTogglePin) },
                )
            }
        }
    }
}

// 常驻开关（本页私有副本）：行内 Switch 自消费点击，带无障碍描述。
@Composable
private fun SessionPinSwitch(file: MemoryFile, onToggle: (MemoryFile, Boolean) -> Unit) {
    val desc = stringResource(R.string.memory_pin_switch)
    Switch(
        checked = file.pinned,
        onCheckedChange = { onToggle(file, it) },
        modifier = Modifier.semantics { contentDescription = desc },
        thumbContent = null,
    )
}
