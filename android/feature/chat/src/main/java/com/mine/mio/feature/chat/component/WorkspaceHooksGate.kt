package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.WorkspaceHookRule
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

private val HooksBannerCorner = 14.dp
private val HooksBannerPadH = 12.dp
private val HooksBannerPadV = 6.dp
private val HookRuleCorner = 10.dp
private val HookRulePad = 10.dp

// 聊天页顶栏下方工作区 `.mio/hooks.json` 零信任门宿主：无文件或已信任时零渲染、零占位。
@Composable
internal fun WorkspaceHooksGateHost(
    workspaceId: String?,
    modifier: Modifier = Modifier,
    workspaceRepoOverride: WorkspaceRepository? = null,
    selectionOverride: ChatSelection? = null,
) {
    val wsId = workspaceId?.takeIf(String::isNotBlank) ?: return
    val api: MioApi? = remember { GlobalContext.getOrNull()?.getOrNull<MioApi>() }
    val selection: ChatSelection? = selectionOverride ?: remember { GlobalContext.getOrNull()?.getOrNull<ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    val workspaceRepo = workspaceRepoOverride ?: api?.assets?.workspaces ?: return
    var status by remember(activeNodeId, wsId) { mutableStateOf<WorkspaceHooksStatus?>(null) }
    var dismissedKey by remember(activeNodeId, wsId) { mutableStateOf<String?>(null) }
    var reviewOpen by remember(activeNodeId, wsId) { mutableStateOf(false) }
    var trusting by remember(activeNodeId, wsId) { mutableStateOf(false) }
    var trustError by remember(activeNodeId, wsId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(activeNodeId, wsId, workspaceRepo) {
        val loaded = com.mine.mio.core.domain.coroutines.runSuspendCatching {
            workspaceRepo.inspectHooks(wsId)
        }.onFailure { err ->
            MineLog.w("WorkspaceHooksGate", "探测工作区钩子状态失败: workspaceId=$wsId", err)
        }.getOrNull()
        if (selection?.activeNodeId?.value.orEmpty() == activeNodeId) {
            status = loaded
        }
    }

    val current = status ?: return
    if (!current.exists || current.trusted) return
    val fpKey = "$activeNodeId:${current.workspaceId}:${current.sha256 ?: current.parseError ?: "raw"}"
    if (dismissedKey == fpKey && !reviewOpen) return

    WorkspaceHooksBannerBar(
        status = current,
        onReview = {
            trustError = null
            reviewOpen = true
        },
        onDismiss = { dismissedKey = fpKey },
        modifier = modifier,
    )

    if (reviewOpen) {
        WorkspaceHooksReviewDialog(
            status = current,
            busy = trusting,
            errorMessage = trustError,
            onKeepBlocked = { if (!trusting) reviewOpen = false },
            onTrust = {
                if (trusting) return@WorkspaceHooksReviewDialog
                val nodeAtTrust = activeNodeId
                scope.launch {
                    trusting = true
                    trustError = null
                    try {
                        val result = com.mine.mio.core.domain.coroutines.runSuspendCatching {
                            workspaceRepo.trustHooks(current.workspaceId, current.sha256)
                        }.onFailure { err ->
                            MineLog.w("WorkspaceHooksGate", "信任工作区钩子失败: workspaceId=${current.workspaceId}", err)
                        }
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust) {
                            val updated = result.getOrNull()
                            if (updated != null) {
                                status = updated
                                reviewOpen = false
                            } else {
                                val detail = result.exceptionOrNull()?.message?.trim().orEmpty()
                                trustError = if (detail.isEmpty()) "信任工作区钩子失败，请稍后重试" else "信任失败：$detail"
                            }
                        }
                    } finally {
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust) {
                            trusting = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun WorkspaceHooksBannerBar(
    status: WorkspaceHooksStatus,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val danger = status.isTampered || !status.parseError.isNullOrBlank()
    val bannerSlot = if (danger) SurfaceSlot.SnackbarError else SurfaceSlot.Card
    val bannerStyle = LocalSurfaceEngine.current.surface(bannerSlot, null)
    val contentColor = if (danger) {
        MaterialTheme.textColors.danger
    } else {
        MaterialTheme.styleColors.colorScheme.onSurface
    }
    val headline = when {
        !status.parseError.isNullOrBlank() -> "工作区 .mio/hooks.json 解析失败：${status.parseError}"
        status.isTampered -> "工作区 .mio/hooks.json 已变更，已重新拦截"
        else -> "检测到未信任的工作区钩子（${status.hooks.size} 条），默认已拦截"
    }

    val bannerShape = LocalMioStyleKit.current.shapes.shapeFor(HooksBannerCorner)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset)
            .surface(bannerStyle, bannerShape),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = HooksBannerPadH, end = Dimens.spacingXs, top = HooksBannerPadV, bottom = HooksBannerPadV),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (status.parseError.isNullOrBlank()) {
                    MioTextButton(onClick = onReview) {
                        Text(text = "审核", color = contentColor)
                    }
                }
                MioTextButton(onClick = onDismiss) {
                    Text(text = "忽略", color = contentColor)
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceHooksReviewDialog(
    status: WorkspaceHooksStatus,
    busy: Boolean,
    errorMessage: String? = null,
    onKeepBlocked: () -> Unit,
    onTrust: () -> Unit,
) {
    MioAlertDialog(
        onDismissRequest = onKeepBlocked,
        title = { Text("审核工作区钩子 (.mio/hooks.json)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                    )
                }
                Text(
                    text = if (status.isTampered) {
                        "警告：当前 .mio/hooks.json 指纹与上次信任时不一致，请确认每条命令无恶意篡改后再放行。"
                    } else {
                        "零信任默认拦截：信任后，Agent 回合将在匹配事件时执行以下本地命令。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.isTampered) MaterialTheme.textColors.danger else MaterialTheme.textColors.secondary,
                )
                status.sha256?.let { sha ->
                    Text(
                        text = "当前 SHA-256：${sha.take(24)}…",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MaterialTheme.mioCodeFontFamily,
                        color = MaterialTheme.textColors.tertiary,
                    )
                }
                val ruleShape = LocalMioStyleKit.current.shapes.shapeFor(HookRuleCorner)
                val ruleStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset)
                status.hooks.forEach { rule ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surface(ruleStyle, ruleShape),
                    ) {
                        Column(
                            modifier = Modifier.padding(HookRulePad),
                            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                        ) {
                            val header = buildString {
                                append(rule.event)
                                rule.matcher?.takeIf(String::isNotBlank)?.let { append(" · matcher=$it") }
                                append(" · ${rule.timeoutSeconds}s")
                            }
                            Text(
                                text = header,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = MaterialTheme.mioCodeFontFamily,
                                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = rule.command,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = MaterialTheme.mioCodeFontFamily,
                                color = MaterialTheme.textColors.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            MioTextButton(onClick = onTrust, enabled = !busy) {
                Text(if (busy) "保存中…" else "信任并启用")
            }
        },
        dismissButton = {
            MioTextButton(onClick = onKeepBlocked, enabled = !busy) {
                Text("保持拦截")
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun WorkspaceHooksBannerPreview() {
    MioTheme {
        WorkspaceHooksBannerBar(
            status = WorkspaceHooksStatus(
                workspaceId = "ws-1",
                exists = true,
                trusted = false,
                sha256 = "1234567890abcdef1234567890abcdef",
                trustedSha256 = "0000000000000000",
                hooks = listOf(WorkspaceHookRule(event = "PostToolUse", command = "pnpm test", matcher = "workenv_write_file")),
            ),
            onReview = {},
            onDismiss = {},
            modifier = Modifier.padding(vertical = Dimens.spacingM),
        )
    }
}
