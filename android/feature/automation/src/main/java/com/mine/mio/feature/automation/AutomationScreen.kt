package com.mine.mio.feature.automation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.automation.component.AutomationListContent
import kotlinx.coroutines.flow.map
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines

// 自动化列表页（2026-11-09 UI 统一）：与提供商列表同款——SettingsPage + EntityCard 气泡 + 三点动作层。
// 开关收进详情页（列表不再带 Switch）；右上角只有「+」新建；onOpenTask 带整任务（详情页首帧兜底快照）。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    onOpenTask: (AutomationTask) -> Unit = {},
    onCreateTask: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
    anchorSessionId: String? = null,
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val sessionState by remember(viewModel, anchorSessionId) {
        viewModel.observeSession(anchorSessionId).map(::SessionLookup)
    }.collectAsStateWithLifecycle(initialValue = null)
    val session = sessionState?.session
    val shown = remember(tasks, anchorSessionId, session) {
        if (anchorSessionId == null) tasks else session?.let { sessionRules(tasks, it) }.orEmpty()
    }
    SettingsPage(
        title = stringResource(if (anchorSessionId == null) R.string.automation_title else R.string.automation_session_title),
        onBack = onBack,
        topBarActions = {
            if (anchorSessionId == null || session != null) {
                MioIconButton(onClick = onCreateTask) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                        contentDescription = stringResource(R.string.automation_create),
                    )
                }
            }
        },
        contentScrollable = false,
    ) {
        when {
            anchorSessionId != null && sessionState == null -> Unit
            anchorSessionId != null && session == null ->
                EmptyStateHint(
                    text = stringResource(R.string.automation_session_missing),
                    modifier = Modifier.fillMaxSize(),
                )
            else -> AutomationListContent(shown, anchorSessionId, viewModel, onOpenTask, loaded = loaded)
        }
    }
}

@Composable
fun AutomationList(
    onOpenTask: (AutomationTask) -> Unit,
    viewModel: AutomationViewModel = koinViewModel(),
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    AutomationListContent(
        tasks = tasks,
        anchorSessionId = null,
        viewModel = viewModel,
        onOpenTask = onOpenTask,
        bottomPadding = MaterialTheme.mioBaselines.segmentTabClearance,
        loaded = loaded,
    )
}

private data class SessionLookup(val session: ChatSession?)

@Preview(showBackground = true)
@Composable
private fun AutomationScreenPreview() {
    MioTheme {
        SettingsPage(title = "自动化", onBack = {}) {
            EntityCard(
                title = "整理记忆",
                subtitle = "子代理 · 全部 · 每 6 轮",
                badge = "内置",
                onClick = {},
                onMore = {},
            )
        }
    }
}
