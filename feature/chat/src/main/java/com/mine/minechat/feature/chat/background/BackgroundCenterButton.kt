package com.mine.minechat.feature.chat.background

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CornerCountBadge
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState
import org.koin.androidx.compose.koinViewModel

// 后台中心二级弹窗路由
internal enum class BackgroundDialog { Subagents, Jobs, Flows, Consolidation }

// 胶囊单槽尺寸：与顶栏圆按钮同径（40dp 槽 + 20dp 图标），由宿主胶囊提供底盘
private val pillSlotSize = 40.dp
private val pillSlotIconSize = 20.dp
// 普通形态 IconButton 内图标（M3 默认 24dp）：定尺寸盒给角标外溢画锚定
private val entryIconSize = 24.dp
// 菜单板圆角（与输入框/展开容器观感同族）
private val menuCorner = 20.dp
// 菜单行尺寸（私有集中）：行首图标 / 间距 / 内边距；宽度不写死（靠 IntrinsicSize.Max 动态撑开，只封顶）
private val MenuRowIconSize = 20.dp
private val MenuRowIconGap = 12.dp
private val MenuRowStatusGap = 12.dp
private val MenuRowStartPadding = 16.dp
private val MenuRowEndPadding = 16.dp
private val MenuRowVerticalPadding = 12.dp
// 宽度上限：状态文案（如沉淀进度）过长时别把菜单撑出屏
private val MenuMaxWidth = 320.dp

// 后台中心入口（普通顶栏形态）：任务图标 + 运行角标（裸数字）；点开 = 锚定下拉三分区菜单（表面 = 输入框同款）
@Composable
internal fun BackgroundCenterIconButton(
    onOpenSubagent: (String) -> Unit = {},
    // 采样源：小面积浮层，允许跨窗采样
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    BackgroundCenterEntry(
        onOpenSubagent = onOpenSubagent,
        hazeState = hazeState,
        modifier = modifier,
    )
}

// 后台中心入口（简洁顶栏胶囊左槽）：裸图标 + 角标 + 菜单/弹窗路由，底盘由宿主胶囊统一渲染
@Composable
internal fun BackgroundCenterPillSlot(
    onOpenSubagent: (String) -> Unit = {},
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    BackgroundCenterEntry(
        onOpenSubagent = onOpenSubagent,
        hazeState = hazeState,
        pillSlot = true,
        modifier = modifier,
    )
}

// 入口本体：角标（裸数字 = 运行中子代理 + 运行中作业 + 本会话沉淀中，全 0 不出）+ 锚定菜单 + 二级弹窗路由
@Composable
private fun BackgroundCenterEntry(
    onOpenSubagent: (String) -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    pillSlot: Boolean = false,
) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val children by viewModel.children.collectAsStateWithLifecycle()
    val runningIds by viewModel.runningSubagentIds.collectAsStateWithLifecycle()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val sessionStatus by viewModel.sessionStatus.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<BackgroundDialog?>(null) }
    // 锚点浮层收口：菜单开合/拦截层/返回键归属统一走 AppPopover（二次点入口 = 收）
    val popover = rememberAppPopoverState()
    // 无焦点弹窗收不到返回键：开着时由本件兜「先关」（否则返回会直接 pop 聊天页）
    BackHandler(enabled = dialog != null) { dialog = null }

    val runningSubagents = children.count { it.id in runningIds }
    val runningJobs = jobs.count { it.state == "running" }
    val consolidating = sessionStatus?.running == true
    val flowRuns = com.mine.minechat.feature.chat.component.LocalFlowRuns.current.value
    val runningFlows = flowRuns.count { it.status == com.mine.minechat.core.model.FlowExecutionStatus.RUNNING }
    val activeCount = runningSubagents + runningJobs + runningFlows + if (consolidating) 1 else 0

    AppPopover(state = popover, modifier = modifier) {
        if (pillSlot) {
            // 胶囊槽：40dp 方槽内 20dp 图标（底盘归宿主胶囊，本槽只管点击与内容）
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(pillSlotSize)
                    .clickable(onClick = popover::toggle),
            ) {
                // 定尺寸图标盒：角标裸数字外溢画不撑槽（同提供商页获取模型，无气泡不被裁）
                Box(Modifier.size(pillSlotIconSize)) {
                    Icon(
                        imageVector = AppIcons.Chat_Task,
                        contentDescription = stringResource(R.string.chat_background_center),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(pillSlotIconSize),
                    )
                    CornerCountBadge(count = activeCount, color = MaterialTheme.textColors.secondary)
                }
            }
        } else {
            IconButton(onClick = popover::toggle) {
                Box(Modifier.size(entryIconSize)) {
                    Icon(
                        imageVector = AppIcons.Chat_Task,
                        contentDescription = stringResource(R.string.chat_background_center),
                        modifier = Modifier.size(entryIconSize),
                    )
                    CornerCountBadge(count = activeCount, color = MaterialTheme.textColors.secondary)
                }
            }
        }
        // 透明壳 + 自绘表面：颗粒/玻璃 + 发丝描边（小面积浮层，跨窗采毛玻璃）
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        DropdownMenu(
            expanded = popover.expanded,
            onDismissRequest = popover::dismiss,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            // 不抢焦点 = 键盘在场也不收（顶栏后台中心是输入态可达的快捷面板）；外点/返回归 AppPopover
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        ) {
            Column(
                // 宽度动态撑开：取「最宽那一行」的自然宽，各行 fillMaxWidth ⇒ 状态列对齐成一条；只做上限保护
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .widthIn(max = MenuMaxWidth)
                    .surface(surfaceStyle, RoundedCornerShape(menuCorner), hazeState),
            ) {
                MenuRow(
                    icon = AppIcons.Agent,
                    title = stringResource(R.string.chat_background_subagents),
                    status = subagentMenuLine(children.size, runningSubagents),
                ) { popover.dismiss(); dialog = BackgroundDialog.Subagents }
                MenuRow(
                    icon = AppIcons.Chat_Task,
                    title = stringResource(R.string.chat_background_jobs),
                    status = jobsMenuLine(jobs.size, runningJobs),
                ) { popover.dismiss(); dialog = BackgroundDialog.Jobs }
                MenuRow(
                    icon = AppIcons.Settings_Flow,
                    title = stringResource(R.string.chat_flow_runs),
                    status = subagentMenuLine(flowRuns.size, runningFlows),
                ) { popover.dismiss(); dialog = BackgroundDialog.Flows }
                MenuRow(
                    icon = AppIcons.Settings_Memory,
                    title = stringResource(R.string.chat_background_consolidation),
                    status = consolidationMenuLine(sessionStatus),
                ) { popover.dismiss(); dialog = BackgroundDialog.Consolidation }
            }
        }
    }

    dialog?.let { target ->
        BackgroundCenterDialogHost(dialog = target, onOpenSubagent = onOpenSubagent, onDismiss = { dialog = null })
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
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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

// 沉淀行状态：只在运行中出「沉淀中」；其余时候整行无状态字（不显示「暂无」「待整理 N 轮」）
@Composable
private fun consolidationMenuLine(session: MemoryConsolidationStatus?): String =
    if (session?.running == true) stringResource(R.string.chat_background_consolidating) else ""

// 菜单行预览（明/暗双版）：暗色版专盯标题色——裸 Text 若漏取 onSurface 会回落到默认黑，
// 在暗底上立刻可见（2026-11-06 暗色模式事故）
@Preview(name = "菜单行 · 浅色", showBackground = true, widthDp = 320)
@Preview(name = "菜单行 · 暗色", showBackground = true, widthDp = 320, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MenuRowPreview() {
    MineChatTheme {
        Column(Modifier.width(IntrinsicSize.Max)) {
            MenuRow(icon = AppIcons.Agent, title = "子代理", status = "暂无", onClick = {})
            MenuRow(icon = AppIcons.Chat_Task, title = "后台任务", status = "运行中 1/3", onClick = {})
            MenuRow(icon = AppIcons.Settings_Memory, title = "记忆沉淀", status = "", onClick = {})
        }
    }
}
