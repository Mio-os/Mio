package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState
import org.koin.androidx.compose.koinViewModel

// 后台中心二级弹窗路由
internal enum class BackgroundDialog { Subagents, Jobs, Consolidation }

// 后台中心入口（普通顶栏形态）：任务图标 + 运行徽章；点开 = 锚定下拉三分区菜单
@Composable
internal fun BackgroundCenterIconButton(
    onOpenSubagent: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackgroundCenterEntry(onOpenSubagent = onOpenSubagent, modifier = modifier)
}

// 后台中心入口（简洁顶栏形态）：与菜单/新建同款 40dp 圆底盘 + 20dp 图标
@Composable
internal fun BackgroundCenterCircleButton(
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
    onOpenSubagent: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackgroundCenterEntry(
        onOpenSubagent = onOpenSubagent,
        surfaceStyle = surfaceStyle,
        hazeState = hazeState,
        modifier = modifier,
    )
}

// 入口本体：徽章（运行中子代理 + 运行中作业 + 沉淀中，全 0 不出）+ 锚定菜单 + 二级弹窗路由
@Composable
private fun BackgroundCenterEntry(
    onOpenSubagent: (String) -> Unit,
    modifier: Modifier = Modifier,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val children by viewModel.children.collectAsStateWithLifecycle()
    val runningIds by viewModel.runningSubagentIds.collectAsStateWithLifecycle()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val sessionStatus by viewModel.sessionStatus.collectAsStateWithLifecycle()
    val globalStatus by viewModel.globalStatus.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<BackgroundDialog?>(null) }

    val runningSubagents = children.count { it.id in runningIds }
    val runningJobs = jobs.count { it.state == "running" }
    val consolidating = (sessionStatus?.running == true) || (globalStatus?.running == true)
    val activeCount = runningSubagents + runningJobs + if (consolidating) 1 else 0

    Box(modifier = modifier) {
        BadgedBox(
            badge = { if (activeCount > 0) Badge { Text(activeCount.toString()) } },
        ) {
            if (surfaceStyle != null) {
                CircleBody(surfaceStyle = surfaceStyle, hazeState = hazeState, onClick = { expanded = true })
            } else {
                IconButton(onClick = { expanded = true }) {
                    Icon(
                        imageVector = AppIcons.Chat_Task,
                        contentDescription = stringResource(R.string.chat_background_center),
                    )
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuRow(
                title = stringResource(R.string.chat_background_subagents),
                status = subagentMenuLine(children.size, runningSubagents),
            ) { expanded = false; dialog = BackgroundDialog.Subagents }
            MenuRow(
                title = stringResource(R.string.chat_background_jobs),
                status = jobsMenuLine(jobs.size, runningJobs),
            ) { expanded = false; dialog = BackgroundDialog.Jobs }
            MenuRow(
                title = stringResource(R.string.chat_background_consolidation),
                status = consolidationMenuLine(sessionStatus, globalStatus),
            ) { expanded = false; dialog = BackgroundDialog.Consolidation }
        }
    }

    dialog?.let { target ->
        BackgroundCenterDialogHost(dialog = target, onOpenSubagent = onOpenSubagent, onDismiss = { dialog = null })
    }
}

// 圆形态底盘：与 ChatTopBarSimple 圆按钮同配方（玻璃闸开 = 真毛玻璃，否则颗粒 + 发丝）
@Composable
private fun CircleBody(surfaceStyle: SurfaceStyle, hazeState: HazeState?, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .surface(surfaceStyle, CircleShape, hazeState)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = AppIcons.Chat_Task,
            contentDescription = stringResource(R.string.chat_background_center),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

// 一行分区：标题 + 运行状态文字；点击进二级弹窗
@Composable
private fun MenuRow(title: String, status: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = onClick,
    )
}

// 三行状态文案（纯 @Composable 取词）
@Composable
private fun subagentMenuLine(total: Int, running: Int): String = when {
    total == 0 -> stringResource(R.string.chat_background_none)
    running > 0 -> stringResource(R.string.chat_background_running_count, running)
    else -> stringResource(R.string.chat_background_total_count, total)
}

@Composable
private fun jobsMenuLine(total: Int, running: Int): String = when {
    total == 0 -> stringResource(R.string.chat_background_none)
    running > 0 -> stringResource(R.string.chat_background_jobs_line, total, running)
    else -> stringResource(R.string.chat_background_total_count, total)
}

@Composable
private fun consolidationMenuLine(
    session: com.mine.minechat.core.model.MemoryConsolidationStatus?,
    global: com.mine.minechat.core.model.MemoryConsolidationStatus?,
): String {
    val active = listOfNotNull(session, global).firstOrNull { it.running }
    return when {
        active != null -> active.progress?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.chat_background_consolidating)
        session != null && session.pendingTurns > 0 ->
            stringResource(R.string.chat_background_pending_turns, session.pendingTurns)
        else -> stringResource(R.string.chat_background_none)
    }
}
