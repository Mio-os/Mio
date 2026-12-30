package com.mine.mio.feature.chat.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppDialogInsetSurface
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.FocuslessScrimDialog
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.feature.chat.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton

private val ApprovalCardMaxWidth = 340.dp
private val ApprovalCodeCorner = 12.dp
private val ApprovalRiskCorner = 10.dp
private val ApprovalExpandedMaxHeight = 180.dp
private val ApprovalTitleIconSize = 20.dp
private const val ApprovalPreviewMaxLines = 3
private const val ApprovalPreviewMaxChars = 140
private const val ApprovalSubtitleMaxChars = 48
private const val LegacyGenericRiskWarning = "此操作将修改工作区或执行宿主机命令，请确认后放行。"

private val RawToolJsonPattern = Regex("""^([A-Za-z0-9_.:-]+)\s+(\{[\s\S]*\})$""")
private val PatchFileLinePattern = Regex("""^(?:\*\*\*\s+(?:Add|Update|Delete)\s+File:\s+|\+\+\+\s+(?:b/)?)(.+)$""")
private val PrioritySummaryKeys = listOf(
    "command", "path", "file_path", "source", "url", "task", "prompt", "title", "name", "action", "query",
)
private val StructuredModePrefixes = listOf("常驻服务 · ", "后台执行 · ")
private val StructuredEnvPrefixes = listOf(
    "原生环境（",
    "容器环境（",
    "ADB 特权环境（",
    "Root 特权环境（",
    "Shell",
)

internal data class ApprovalHeaderSplit(
    val subtitle: String?,
    val body: String,
)

internal data class ApprovalDisplaySummary(
    val subtitle: String?,
    val previewText: String,
    val fullText: String,
    val expandable: Boolean,
    val riskWarning: String?,
)

// 将 displayText 拆分为「可选副标题 + 命令/操作本体」：
// 1. 优先按显式命令分隔符 `\n$ ` 拆分（如 `描述\n$ cmd`）；
// 2. 其次按结构化前缀表识别 WorkEnvShellTools 产出的环境头（模式标签 + 已知环境前缀），杜绝零散关键词 contains 误判普通命令。
internal fun splitApprovalHeaderAndBody(normalized: String): ApprovalHeaderSplit {
    val dollarIdx = normalized.indexOf("\n$ ")
    if (dollarIdx > 0) {
        val subtitle = normalized.substring(0, dollarIdx).trim().take(ApprovalSubtitleMaxChars).ifBlank { null }
        val body = normalized.substring(dollarIdx + 3).trim()
        return ApprovalHeaderSplit(subtitle = subtitle, body = body)
    }
    val firstNewline = normalized.indexOf('\n')
    if (firstNewline <= 0) return ApprovalHeaderSplit(subtitle = null, body = normalized)

    val head = normalized.substring(0, firstNewline).trim()
    val tail = normalized.substring(firstNewline + 1).trim()
    if (tail.isEmpty() || !isStructuredEnvHeader(head)) {
        return ApprovalHeaderSplit(subtitle = null, body = normalized)
    }
    return ApprovalHeaderSplit(subtitle = head.take(ApprovalSubtitleMaxChars), body = tail)
}

private fun isStructuredEnvHeader(head: String): Boolean {
    if (head.length > ApprovalSubtitleMaxChars) return false
    val afterMode = StructuredModePrefixes.firstOrNull { head.startsWith(it) }
        ?.let { head.removePrefix(it).trimStart() }
    if (afterMode != null) return true
    return StructuredEnvPrefixes.any { prefix -> head.startsWith(prefix, ignoreCase = true) }
}

// 将后端传来的 displayText 与 riskWarning 收口为「精简预览 + 可按需展开全文」：
// - 过滤旧版对所有普通命令盲发的大段样板警告；
// - 拆分描述与命令本体，并对未重写摘要的工具 JSON 自动提取核心参数，杜绝弹窗中间塞满原始大段文本。
internal fun summarizeApprovalDisplay(
    toolName: String,
    displayText: String,
    riskWarning: String?,
): ApprovalDisplaySummary {
    val cleanWarning = riskWarning
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != LegacyGenericRiskWarning }

    val normalized = displayText.replace("\r\n", "\n").trim()
    if (normalized.isEmpty()) {
        val fallback = toolName.ifBlank { "执行操作" }
        return ApprovalDisplaySummary(null, fallback, fallback, false, cleanWarning)
    }

    val split = splitApprovalHeaderAndBody(normalized)
    val subtitle = split.subtitle
    var body = split.body
    val full = split.body

    val jsonMatch = RawToolJsonPattern.matchEntire(body)
    if (jsonMatch != null) {
        val parsed = runCatching { Json.parseToJsonElement(jsonMatch.groupValues[2]) as? JsonObject }.getOrNull()
        if (parsed != null) {
            val compacted = compactJsonArgs(jsonMatch.groupValues[1], parsed)
            if (compacted != null) {
                body = compacted
            }
        }
    }

    val lines = body.lines().filter { it.isNotBlank() }
    val compactPreview = buildPreview(lines)
    val normalizedFull = full.lines().filter { it.isNotBlank() }.joinToString("\n")
    val expandable = lines.size > ApprovalPreviewMaxLines ||
        body.length > ApprovalPreviewMaxChars ||
        normalizedFull != compactPreview

    return ApprovalDisplaySummary(
        subtitle = subtitle,
        previewText = compactPreview,
        fullText = full,
        expandable = expandable,
        riskWarning = cleanWarning,
    )
}

private fun compactJsonArgs(toolName: String, obj: JsonObject): String? {
    val patchRaw = (obj["patch"] ?: obj["patch_text"])?.let { (it as? JsonPrimitive)?.contentOrNull }
    if (!patchRaw.isNullOrBlank()) {
        val files = patchRaw.lineSequence()
            .mapNotNull { line -> PatchFileLinePattern.matchEntire(line.trim())?.groupValues?.get(1)?.trim() }
            .filter { it.isNotEmpty() && it != "/dev/null" }
            .distinct()
            .toList()
        return if (files.isEmpty()) {
            "应用补丁"
        } else {
            val shown = files.take(3).joinToString(", ")
            val suffix = if (files.size > 3) " 等 ${files.size} 个文件" else ""
            "应用补丁：$shown$suffix"
        }
    }

    val codeRaw = (obj["code"] ?: obj["script"])?.let { (it as? JsonPrimitive)?.contentOrNull }
    if (!codeRaw.isNullOrBlank()) {
        val codeLines = codeRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val head = codeLines.firstOrNull().orEmpty().take(80)
        return if (codeLines.size > 1) "$head（共 ${codeLines.size} 行）" else head
    }

    val src = (obj["source"] as? JsonPrimitive)?.contentOrNull?.trim()
    val dst = (obj["destination"] as? JsonPrimitive)?.contentOrNull?.trim()
    if (!src.isNullOrEmpty() && !dst.isNullOrEmpty()) return "$src -> $dst"

    for (key in PrioritySummaryKeys) {
        val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
        if (!value.isNullOrEmpty()) return value
    }

    return if (obj.isEmpty()) toolName else "$toolName（${obj.keys.take(3).joinToString(", ")}）"
}

private fun buildPreview(nonEmptyLines: List<String>): String {
    if (nonEmptyLines.isEmpty()) return ""
    val joined = nonEmptyLines.take(ApprovalPreviewMaxLines).joinToString("\n")
    return if (joined.length <= ApprovalPreviewMaxChars) {
        joined
    } else {
        joined.take(ApprovalPreviewMaxChars - 1).trimEnd() + "…"
    }
}

private fun approvalTitleRes(toolName: String): Int = when (toolName) {
    "workenv_shell" -> R.string.chat_tool_approval_shell_title
    "workenv_write_file", "workenv_edit_file", "workenv_apply_patch", "workenv_move_file" ->
        R.string.chat_tool_approval_file_write_title
    "workenv_delete_file" -> R.string.chat_tool_approval_file_delete_title
    "agent_run", "agent_send" -> R.string.chat_tool_approval_subagent_title
    else -> R.string.chat_tool_approval_title
}

// 命令授权居中浮窗（套无焦点遮罩壳 FocuslessScrimDialog）：
// - 正在打字时弹出绝不抢焦点、不收软键盘，卡片自动居中于键盘上方可视区；
// - 外层 AppDialogSurface（surfaceContainerHigh）+ 内层 AppDialogInsetSurface（surfaceContainer），色彩自然过渡不割裂；
// - 默认精简展示最多 3 行核心命令/摘要，超长内容按需展开，按钮精简为左右等宽单行两态。
@Composable
internal fun ShellApprovalDialog(
    request: ToolApprovalRequest,
    onDecision: (allow: Boolean, rememberPattern: String?) -> Unit,
) {
    BackHandler(enabled = com.mine.mio.core.designsystem.component.LocalNavForeground.current) {}
    FocuslessScrimDialog(
        onDismiss = {},
        dismissOnScrimClick = false,
    ) {
        ShellApprovalCard(request = request, onDecision = onDecision)
    }
}

@Composable
internal fun ShellApprovalCard(
    request: ToolApprovalRequest,
    onDecision: (allow: Boolean, rememberPattern: String?) -> Unit,
) {
    val summary = remember(request.id, request.toolName, request.displayText, request.riskWarning) {
        summarizeApprovalDisplay(request.toolName, request.displayText, request.riskWarning)
    }
    var expanded by remember(request.id) { mutableStateOf(false) }

    AppDialogSurface(
        modifier = Modifier
            .padding(horizontal = Dimens.spacingXl)
            .widthIn(max = ApprovalCardMaxWidth)
            .fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(mioSpring())
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Shell),
                        contentDescription = null,
                        tint = MaterialTheme.styleColors.colorScheme.primary,
                        modifier = Modifier.size(ApprovalTitleIconSize),
                    )
                    Text(
                        text = stringResource(approvalTitleRes(request.toolName)),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                summary.subtitle?.let { sub ->
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            summary.riskWarning?.let { warning ->
                val riskShape = LocalMioStyleKit.current.shapes.shapeFor(ApprovalRiskCorner)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surface(
                            LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null),
                            riskShape,
                        ),
                ) {
                    Text(
                        text = warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                        modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                    )
                }
            }

            AppDialogInsetSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = LocalMioStyleKit.current.shapes.shapeFor(ApprovalCodeCorner),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        val contentModifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (expanded) {
                                    Modifier
                                        .heightIn(max = ApprovalExpandedMaxHeight)
                                        .verticalScroll(rememberScrollState())
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS)
                        Text(
                            text = if (expanded) summary.fullText else summary.previewText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = MaterialTheme.mioCodeFontFamily,
                            color = MaterialTheme.textColors.primary,
                            maxLines = if (expanded) Int.MAX_VALUE else ApprovalPreviewMaxLines,
                            overflow = TextOverflow.Ellipsis,
                            modifier = contentModifier,
                        )
                    }
                    if (summary.expandable) {
                        Text(
                            text = stringResource(
                                if (expanded) R.string.chat_tool_approval_collapse else R.string.chat_tool_approval_expand,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.styleColors.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = Dimens.spacingS, bottom = Dimens.spacingXs)
                                .clip(LocalMioStyleKit.current.tokens.shapes.control)
                                .clickable(role = Role.Button) { expanded = !expanded }
                                .padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                MioOutlinedButton(
                    onClick = { onDecision(false, null) },
                    border = BorderStroke(MaterialTheme.mioBorders.hairline, MaterialTheme.styleColors.colorScheme.outlineVariant),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.chat_shell_deny),
                        color = MaterialTheme.textColors.danger,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MioButton(
                    onClick = { onDecision(true, null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.chat_shell_allow_once),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ShellApprovalDialogPreview() {
    MioTheme {
        ShellApprovalCard(
            request = ToolApprovalRequest(
                id = "req-1",
                sessionId = "session-1",
                toolName = "workenv_shell",
                displayText = "运行模块测试\n$ ./gradlew :core:workenv:test",
                riskWarning = null,
            ),
            onDecision = { _, _ -> },
        )
    }
}
