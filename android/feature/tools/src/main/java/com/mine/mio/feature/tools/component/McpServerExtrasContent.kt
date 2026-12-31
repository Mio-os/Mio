package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.McpPromptArgument
import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpPromptResult
import com.mine.mio.core.model.McpReadSkillFileResult
import com.mine.mio.core.model.McpResourceInfo
import com.mine.mio.core.model.McpSkillFileInfo
import com.mine.mio.core.model.McpSkillInfo
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

private val PreviewBoxCorner = 10.dp
private val PreviewBoxPad = 10.dp

// MCP 扩展页签：承载 Prompts（提示模板渲染）、Resources（只读预览）与 SEP-2640 Skills（SHA-256 强校验读取）。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun McpServerExtrasContent(
    enabled: Boolean,
    loading: Boolean,
    error: String?,
    prompts: List<McpPromptInfo>,
    resources: List<McpResourceInfo>,
    skills: List<McpSkillInfo>,
    onRenderPrompt: suspend (String, Map<String, String>) -> Result<McpPromptResult>,
    onReadResource: suspend (String) -> Result<String>,
    onReadSkillFile: suspend (String, String?) -> Result<McpReadSkillFileResult>,
    modifier: Modifier = Modifier,
) {
    var subTab by remember { mutableIntStateOf(0) }
    var activePrompt by remember { mutableStateOf<McpPromptInfo?>(null) }
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewBadge by remember { mutableStateOf<String?>(null) }
    var previewText by remember { mutableStateOf("") }
    var busyPreview by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val topInset = LocalSettingsTabsTopInset.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = topInset + MaterialTheme.mioSpacing.s,
                bottom = MaterialTheme.mioSpacing.xxl,
            ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            MioChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("提示模板 (${prompts.size})") },
            )
            MioChip(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                label = { Text("资源 (${resources.size})") },
            )
            MioChip(
                selected = subTab == 2,
                onClick = { subTab = 2 },
                label = { Text("技能 (${skills.size})") },
            )
        }

        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }

        if (!enabled) {
            EmptyStateHint(text = "服务已停用，启用后可探测扩展能力", scrollable = false)
        } else if (loading && prompts.isEmpty() && resources.isEmpty() && skills.isEmpty()) {
            EmptyStateHint(text = "正在探测扩展能力…", scrollable = false)
        } else {
            when (subTab) {
                0 -> PromptsSection(prompts = prompts, onSelect = { activePrompt = it })
                1 -> ResourcesSection(
                    resources = resources,
                    busy = busyPreview,
                    onOpen = { res ->
                        if (busyPreview) return@ResourcesSection
                        scope.launch {
                            busyPreview = true
                            try {
                                val result = runSuspendCatching { onReadResource(res.uri) }
                                    .fold(onSuccess = { it }, onFailure = { Result.failure(it) })
                                previewTitle = res.name
                                previewBadge = res.mimeType
                                previewText = result.getOrElse { err ->
                                    MineLog.w("McpExtras", "读取 MCP 资源失败：${res.uri}", err)
                                    "读取失败：${err.message ?: "未知错误"}"
                                }.ifBlank { "暂无" }
                            } finally {
                                busyPreview = false
                            }
                        }
                    },
                )
                else -> SkillsSection(
                    skills = skills,
                    busy = busyPreview,
                    onReadFile = { skill, file ->
                        if (busyPreview) return@SkillsSection
                        scope.launch {
                            busyPreview = true
                            try {
                                val uri = resolveSkillFileUri(skill.uri, file.path)
                                val result = runSuspendCatching { onReadSkillFile(uri, file.sha256) }
                                    .fold(onSuccess = { it }, onFailure = { Result.failure(it) })
                                previewTitle = "${skill.name} / ${file.path}"
                                result.onSuccess { ok ->
                                    previewBadge = if (ok.verified) "SHA-256 校验通过 · ${ok.sha256.take(12)}" else "已读取（无预期哈希）"
                                    previewText = ok.text.ifBlank { "暂无" }
                                }.onFailure { err ->
                                    MineLog.w("McpExtras", "读取 MCP 技能文件失败：$uri", err)
                                    previewBadge = "校验或读取失败"
                                    previewText = err.message ?: "未知错误"
                                }
                            } finally {
                                busyPreview = false
                            }
                        }
                    },
                )
            }
        }
    }

    activePrompt?.let { prompt ->
        McpPromptRenderDialog(
            prompt = prompt,
            onRender = { args -> onRenderPrompt(prompt.name, args) },
            onDismiss = { activePrompt = null },
        )
    }

    previewTitle?.let { title ->
        MioModalBottomSheet(onDismissRequest = { previewTitle = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                    .padding(bottom = MaterialTheme.mioSpacing.xxl),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.textColors.primary,
                )
                previewBadge?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.link,
                    )
                }
                SheetDetailSection(title = "内容") {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = MaterialTheme.mioCodeFontFamily,
                        color = MaterialTheme.textColors.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptsSection(prompts: List<McpPromptInfo>, onSelect: (McpPromptInfo) -> Unit) {
    if (prompts.isEmpty()) {
        EmptyStateHint(text = stringResource(DesignR.string.common_empty), scrollable = false)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        prompts.forEach { p ->
            val argText = p.arguments.joinToString(" · ") { a -> if (a.required) "${a.name}*" else a.name }
            EntityCard(
                title = p.name,
                subtitle = listOfNotNull(p.description?.takeIf(String::isNotBlank), argText.takeIf(String::isNotBlank))
                    .joinToString(" · ")
                    .ifBlank { "点击填写参数试渲染" },
                onClick = { onSelect(p) },
            )
        }
    }
}

@Composable
private fun ResourcesSection(
    resources: List<McpResourceInfo>,
    busy: Boolean,
    onOpen: (McpResourceInfo) -> Unit,
) {
    if (resources.isEmpty()) {
        EmptyStateHint(text = stringResource(DesignR.string.common_empty), scrollable = false)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        resources.forEach { res ->
            EntityCard(
                title = res.name,
                subtitle = listOfNotNull(res.mimeType, res.uri).joinToString(" · "),
                onClick = { if (!busy) onOpen(res) },
            )
        }
    }
}

@Composable
private fun SkillsSection(
    skills: List<McpSkillInfo>,
    busy: Boolean,
    onReadFile: (McpSkillInfo, McpSkillFileInfo) -> Unit,
) {
    if (skills.isEmpty()) {
        EmptyStateHint(text = stringResource(DesignR.string.common_empty), scrollable = false)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        skills.forEach { skill ->
            val firstFile = skill.files.firstOrNull { it.path.endsWith("SKILL.md", ignoreCase = true) }
                ?: skill.files.firstOrNull()
            EntityCard(
                title = skill.name,
                subtitle = buildString {
                    if (skill.description.isNotBlank()) append(skill.description).append(" · ")
                    append("${skill.files.size} 个文件")
                },
                onClick = { if (!busy && firstFile != null) onReadFile(skill, firstFile) },
            )
        }
    }
}

@Composable
private fun McpPromptRenderDialog(
    prompt: McpPromptInfo,
    onRender: suspend (Map<String, String>) -> Result<McpPromptResult>,
    onDismiss: () -> Unit,
) {
    val argMap = remember(prompt.name) { mutableStateMapOf<String, String>() }
    var rendering by remember { mutableStateOf(false) }
    var renderedText by remember { mutableStateOf<String?>(null) }
    var errText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(prompt.name) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                prompt.description?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
                }
                prompt.arguments.forEach { arg ->
                    EditorTextField(
                        label = if (arg.required) "${arg.name} *" else arg.name,
                        value = argMap[arg.name].orEmpty(),
                        onValueChange = { argMap[arg.name] = it },
                        supportingText = arg.description,
                    )
                }
                errText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
                }
                renderedText?.let { text ->
                    val boxShape = LocalMioStyleKit.current.shapes.shapeFor(PreviewBoxCorner)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), boxShape),
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = MaterialTheme.mioCodeFontFamily,
                            modifier = Modifier.padding(PreviewBoxPad),
                        )
                    }
                }
            }
        },
        confirmButton = {
            MioTextButton(
                enabled = !rendering,
                onClick = {
                    if (rendering) return@MioTextButton
                    rendering = true
                    errText = null
                    scope.launch {
                        try {
                            runSuspendCatching { onRender(argMap.toMap()) }
                                .fold(onSuccess = { it }, onFailure = { Result.failure(it) })
                                .onSuccess { res ->
                                    renderedText = res.messages.joinToString("\n\n") { m ->
                                        val body = when (val c = m.content) {
                                            is JsonPrimitive -> c.contentOrNull ?: c.toString()
                                            is JsonObject -> (c["text"] as? JsonPrimitive)?.contentOrNull ?: c.toString()
                                            else -> c.toString()
                                        }
                                        "[${m.role}]\n$body"
                                    }.ifBlank { "（无消息内容）" }
                                }.onFailure { err ->
                                    MineLog.w("McpExtras", "渲染 MCP 提示模板失败：${prompt.name}", err)
                                    errText = err.message ?: "渲染失败"
                                }
                        } finally {
                            rendering = false
                        }
                    }
                },
            ) { Text(if (rendering) "渲染中…" else "试渲染") }
        },
        dismissButton = { MioTextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

private fun resolveSkillFileUri(skillUri: String, filePath: String): String {
    if ("://" in filePath) return filePath
    return "${skillUri.trimEnd('/')}/${filePath.trimStart('/')}"
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun McpServerExtrasContentPreview() {
    MioTheme {
        McpServerExtrasContent(
            enabled = true,
            loading = false,
            error = null,
            prompts = listOf(McpPromptInfo("code_review", "审查代码变更", listOf(McpPromptArgument("branch", required = true)))),
            resources = listOf(McpResourceInfo("docs://guide.md", "Guide", mimeType = "text/markdown")),
            skills = listOf(McpSkillInfo("skill://docs/audit", "audit", "安全审计技能", files = listOf(McpSkillFileInfo("SKILL.md", "deadbeef")))),
            onRenderPrompt = { _, _ -> Result.success(McpPromptResult()) },
            onReadResource = { Result.success("") },
            onReadSkillFile = { _, _ -> Result.success(McpReadSkillFileResult("", "", "", true)) },
        )
    }
}
