package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.model.WorkspaceHookRule
import com.mine.mio.core.model.WorkspaceHooksStatus
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import com.mine.mio.core.designsystem.component.MioAlertDialog

private val HookBannerElevation = 2.dp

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
) {
    val wsId = workspaceId?.takeIf(String::isNotBlank) ?: return
    val api: MioApi? = remember { GlobalContext.getOrNull()?.getOrNull<MioApi>() }
    val workspaceRepo = api?.assets?.workspaces ?: return
    var status by remember(wsId) { mutableStateOf<WorkspaceHooksStatus?>(null) }
    var dismissedKey by remember(wsId) { mutableStateOf<String?>(null) }
    var reviewOpen by remember(wsId) { mutableStateOf(false) }
    var trusting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(wsId, workspaceRepo) {
        status = com.mine.mio.core.domain.coroutines.runSuspendCatching {
            workspaceRepo.inspectHooks(wsId)
        }.getOrNull()
    }

    val current = status ?: return
    if (!current.exists || current.trusted) return
    val fpKey = "${current.workspaceId}:${current.sha256 ?: current.parseError ?: "raw"}"
    if (dismissedKey == fpKey && !reviewOpen) return

    WorkspaceHooksBannerBar(
        status = current,
        onReview = { reviewOpen = true },
        onDismiss = { dismissedKey = fpKey },
        modifier = modifier,
    )

    if (reviewOpen) {
        WorkspaceHooksReviewDialog(
            status = current,
            busy = trusting,
            onKeepBlocked = { if (!trusting) reviewOpen = false },
            onTrust = {
                if (trusting) return@WorkspaceHooksReviewDialog
                scope.launch {
                    trusting = true
                    try {
                        val updated = com.mine.mio.core.domain.coroutines.runSuspendCatching {
                            workspaceRepo.trustHooks(current.workspaceId, current.sha256)
                        }.getOrNull()
                        if (updated != null) {
                            status = updated
                            reviewOpen = false
                        }
                    } finally {
                        trusting = false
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
    val container = if (danger) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (danger) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    val headline = when {
        !status.parseError.isNullOrBlank() -> "工作区 .mio/hooks.json 解析失败：${status.parseError}"
        status.isTampered -> "工作区 .mio/hooks.json 已变更，已重新拦截"
        else -> "检测到未信任的工作区钩子（${status.hooks.size} 条），默认已拦截"
    }

    Surface(
        shape = RoundedCornerShape(HooksBannerCorner),
        color = container,
        tonalElevation = HookBannerElevation,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset),
    ) {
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
                TextButton(onClick = onReview) {
                    Text(text = "审核", color = contentColor)
                }
            }
            TextButton(onClick = onDismiss) {
                Text(text = "忽略", color = contentColor)
            }
        }
    }
}

@Composable
internal fun WorkspaceHooksReviewDialog(
    status: WorkspaceHooksStatus,
    busy: Boolean,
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
                        fontFamily = FontFamily.Monospace,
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
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = rule.command,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.textColors.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onTrust, enabled = !busy) {
                Text(if (busy) "保存中…" else "信任并启用")
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepBlocked, enabled = !busy) {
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
