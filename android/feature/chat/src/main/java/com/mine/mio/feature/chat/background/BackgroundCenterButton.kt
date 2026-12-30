package com.mine.mio.feature.chat.background

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.WorkspaceCheckpoint
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CornerCountBadge
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.androidx.compose.koinViewModel

// 后台中心二级弹窗路由
internal enum class BackgroundDialog { Subagents, Jobs, Checkpoints }

// 全局共享浏览器入口槽（app 壳注入稳定柄，状态只在后台中心槽叶节点订阅，避免浏览器进度刷新触发整页 ChatScreen 重组）。
data class GlobalBrowserStatus(
    val pageCount: Int = 0,
    val working: Boolean = false,
)

class GlobalBrowserEntry(
    val status: StateFlow<GlobalBrowserStatus> = MutableStateFlow(GlobalBrowserStatus()),
    val onOpen: () -> Unit = {},
)

val LocalGlobalBrowserEntry = compositionLocalOf<GlobalBrowserEntry?> { null }

// 胶囊单槽尺寸：与顶栏圆按钮同径（40dp 槽 + 20dp 图标），由宿主胶囊提供底盘
private val pillSlotSize = 40.dp
private val pillSlotIconSize = 20.dp
// 菜单板圆角（与输入框/展开容器观感同族）
private val menuCorner = 20.dp
// 菜单行尺寸（私有集中）：行首图标 / 间距 / 内边距；宽度不写死（靠 IntrinsicSize.Max 动态撑开，只封顶）
private val MenuRowIconSize = 20.dp
private val MenuRowIconGap = 12.dp
private val MenuRowStatusGap = 12.dp
private val MenuRowStartPadding = 16.dp
private val MenuRowEndPadding = 16.dp
private val MenuRowVerticalPadding = 12.dp
// 宽度上限：运行状态文案过长时别把菜单撑出屏
private val MenuMaxWidth = 320.dp

// 后台中心入口（简洁顶栏胶囊中槽）：裸图标 + 角标 + 菜单/弹窗路由，底盘由宿主胶囊统一渲染。
// 子代理与后台作业严格按当前页面 sessionId 隔离；仅全局共享浏览器跨会话可见。
@Composable
internal fun BackgroundCenterPillSlot(
    sessionId: String?,
    onOpenSubagent: (String) -> Unit = {},
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    val children by remember(viewModel, activeNodeId, sessionId) { viewModel.childrenFor(sessionId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val runningIds by remember(viewModel, activeNodeId, sessionId) { viewModel.runningSubagentIdsFor(sessionId) }
        .collectAsStateWithLifecycle(initialValue = emptySet())
    val jobs by remember(viewModel, activeNodeId, sessionId) { viewModel.jobsFor(sessionId) }
        .collectAsStateWithLifecycle(initialValue = viewModel.currentJobsFor(sessionId))
    var dialog by remember(activeNodeId, sessionId) { mutableStateOf<BackgroundDialog?>(null) }
    var checkpoints by remember(activeNodeId, sessionId) { mutableStateOf<List<WorkspaceCheckpoint>>(emptyList()) }
    // 锚点浮层收口：菜单开合/拦截层/返回键归属统一走 AppPopover（二次点入口 = 收）
    val popover = rememberAppPopoverState()
    LaunchedEffect(activeNodeId, sessionId, popover.expanded, dialog) {
        if (popover.expanded || dialog == BackgroundDialog.Checkpoints) {
            val loaded = viewModel.loadCheckpoints(sessionId)
            if (selection?.activeNodeId?.value.orEmpty() == activeNodeId) {
                checkpoints = loaded
            }
        }
    }
    // 无焦点弹窗收不到返回键：开着时由本件兜「先关」（否则返回会直接 pop 聊天页）；退至非前台路由时自动收起
    val isForeground = LocalNavForeground.current
    LaunchedEffect(dialog, isForeground) {
        if (dialog != null && !isForeground) dialog = null
    }
    BackHandler(enabled = dialog != null && isForeground) { dialog = null }

    val runningSubagents = children.count { it.id in runningIds }
    val runningJobs = jobs.count { it.state == "running" }
    val browserEntry = LocalGlobalBrowserEntry.current
    val browserStatus by (browserEntry?.status ?: remember { MutableStateFlow(GlobalBrowserStatus()) }).collectAsStateWithLifecycle()
    val activeCount = runningSubagents + runningJobs + if (browserStatus.working) 1 else 0

    // 保留原毛玻璃 / 噪声颗粒 / 发丝描边材质：同窗 Overlay 下直接采样聊天背景，零跨窗错位
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    val iconPack = LocalMioIconPack.current
    val pillShape = MaterialTheme.mioShapes.pill
    MorphPopup(
        state = popover,
        modifier = modifier,
        hideAnchorWhileOpen = true,
        cornerRadius = menuCorner,
        surfaceStyle = surfaceStyle,
        hazeState = hazeState,
        anchor = {
            // 胶囊槽：40dp 方槽内 20dp 图标（底盘归宿主胶囊，本槽只管点击与内容）
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(pillSlotSize)
                    .clip(pillShape)
                    .clickable(onClick = popover::toggle),
            ) {
                // 定尺寸图标盒：角标裸数字外溢画不撑槽（同提供商页获取模型，无气泡不被裁）
                Box(Modifier.size(pillSlotIconSize)) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.ChatTask),
                        contentDescription = stringResource(R.string.chat_background_center),
                        tint = MaterialTheme.styleColors.colorScheme.onSurface,
                        modifier = Modifier.size(pillSlotIconSize),
                    )
                    CornerCountBadge(count = activeCount)
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .widthIn(max = MenuMaxWidth),
        ) {
            MenuRow(
                icon = iconPack.resolve(MioIconKey.AiAgent),
                title = stringResource(R.string.chat_background_subagents),
                status = subagentMenuLine(children.size, runningSubagents),
            ) { popover.dismiss(); dialog = BackgroundDialog.Subagents }
            MenuRow(
                icon = iconPack.resolve(MioIconKey.ChatTask),
                title = stringResource(R.string.chat_background_jobs),
                status = jobsMenuLine(jobs.size, runningJobs),
            ) { popover.dismiss(); dialog = BackgroundDialog.Jobs }
            MenuRow(
                icon = iconPack.resolve(MioIconKey.History),
                title = "代码快照",
                status = if (checkpoints.isNotEmpty()) "${checkpoints.size} 个" else "",
            ) { popover.dismiss(); dialog = BackgroundDialog.Checkpoints }
            if (browserEntry != null) {
                MioDivider(
                    modifier = Modifier.padding(horizontal = MenuRowStartPadding),
                )
                MenuRow(
                    icon = iconPack.resolve(MioIconKey.OpenExternal),
                    title = stringResource(R.string.chat_background_browser),
                    status = browserMenuLine(browserStatus.pageCount, browserStatus.working),
                ) { popover.dismiss(); browserEntry.onOpen() }
            }
        }
    }

    if (isForeground) {
        dialog?.let { target ->
            BackgroundCenterDialogHost(
                dialog = target,
                children = children,
                runningSubagentIds = runningIds,
                jobs = jobs,
                checkpoints = checkpoints,
                onOpenSubagent = onOpenSubagent,
                onDeleteSubagent = viewModel::deleteSubagent,
                onCancelJob = viewModel::cancelJob,
                readJobOutput = viewModel::readJobOutput,
                onRestoreCheckpoint = { cp ->
                    val nodeAtRestore = activeNodeId
                    val sid = sessionId.orEmpty()
                    viewModel.restoreCheckpoint(sid, cp.id).also { res ->
                        if (res.isSuccess && selection?.activeNodeId?.value.orEmpty() == nodeAtRestore) {
                            val reloaded = viewModel.loadCheckpoints(sessionId)
                            if (selection?.activeNodeId?.value.orEmpty() == nodeAtRestore) {
                                checkpoints = reloaded
                            }
                        }
                    }
                },
                onDismiss = { dialog = null },
            )
        }
    }
}

// 一行分区：行首图标 + 标题（占中）+ 状态（贴右）；点击进二级弹窗。
// 宽度不写死：外层 Column 用 IntrinsicSize.Max 取「最宽那一行」，各行 fillMaxWidth ⇒ 状态列自然右对齐成一条。
// 状态空串 = 该行无状态（不占位、不出分隔间距）。
@Composable
internal fun MenuRow(
    icon: ImageVector,
    title: String,
    status: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(
                start = MenuRowStartPadding,
                end = MenuRowEndPadding,
                top = MenuRowVerticalPadding,
                bottom = MenuRowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MenuRowIconSize),
        )
        Spacer(Modifier.width(MenuRowIconGap))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            // 必须显式取 onSurface：本行已不是 DropdownMenuItem（那件才会提供内容色），
            // 裸 Text 会回落到 LocalContentColor 默认值 Color.Black ⇒ 暗色模式下黑字压深底
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (status.isNotBlank()) {
            Spacer(Modifier.width(MenuRowStatusGap))
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
private fun browserMenuLine(pageCount: Int, working: Boolean): String = when {
    pageCount <= 0 -> stringResource(R.string.chat_background_none)
    working -> stringResource(R.string.chat_background_browser_working, pageCount)
    else -> stringResource(R.string.chat_background_browser_pages, pageCount)
}

// 菜单行预览（明/暗双版）：暗色版专盯标题色——裸 Text 若漏取 onSurface 会回落到默认黑，
// 在暗底上立刻可见（2026-11-06 暗色模式事故）
@Preview(name = "菜单行 · 浅色", showBackground = true, widthDp = 320)
@Preview(name = "菜单行 · 暗色", showBackground = true, widthDp = 320, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MenuRowPreview() {
    MioTheme {
        val iconPack = LocalMioIconPack.current
        Column(Modifier.width(IntrinsicSize.Max)) {
            MenuRow(icon = iconPack.resolve(MioIconKey.AiAgent), title = "子代理", status = "暂无", onClick = {})
            MenuRow(icon = iconPack.resolve(MioIconKey.ChatTask), title = "后台任务", status = "运行中 1/3", onClick = {})
        }
    }
}
