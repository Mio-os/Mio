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
import androidx.compose.runtime.mutableLongStateOf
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
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.ProjectSkillFileContent
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

private val SkillBannerCorner = 14.dp
private val SkillBannerPadH = 12.dp
private val SkillBannerPadV = 6.dp
private val SkillCardCorner = 10.dp
private val SkillCardPad = 10.dp
private val SkillPreviewPad = 8.dp
private val SkillPreviewCorner = 8.dp

// 聊天页顶栏下方工作区项目技能零信任门宿主：无未信任技能时零渲染、零占位。
@Composable
internal fun WorkspaceProjectSkillsGateHost(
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
    var skills by remember(activeNodeId, wsId) { mutableStateOf<List<ProjectSkillStatus>>(emptyList()) }
    var dismissedKey by remember(activeNodeId, wsId) { mutableStateOf<String?>(null) }
    var reviewOpen by remember(activeNodeId, wsId) { mutableStateOf(false) }
    var trustingPath by remember(activeNodeId, wsId) { mutableStateOf<String?>(null) }
    var trustError by remember(activeNodeId, wsId) { mutableStateOf<String?>(null) }
    val projectSkillsRevision by remember(workspaceRepo) {
        workspaceRepo.projectSkillsRevision
    }.collectAsStateWithLifecycle(initialValue = 0L)
    var lastLoadedRevision by remember(activeNodeId, wsId) { mutableLongStateOf(projectSkillsRevision) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(activeNodeId, wsId, workspaceRepo, projectSkillsRevision) {
        if (projectSkillsRevision != lastLoadedRevision) {
            dismissedKey = null
            lastLoadedRevision = projectSkillsRevision
        }
        val loaded = runSuspendCatching {
            workspaceRepo.inspectProjectSkills(wsId)
        }.onFailure { err ->
            MineLog.w("WorkspaceProjectSkillsGate", "探测工作区项目技能失败: workspaceId=$wsId", err)
        }.getOrDefault(emptyList())
        if (selection?.activeNodeId?.value.orEmpty() == activeNodeId) {
            skills = loaded
        }
    }

    val untrusted = remember(skills) { skills.filter { !it.trusted } }
    if (untrusted.isEmpty()) return
    val fpKey = remember(activeNodeId, wsId, untrusted) {
        "$activeNodeId:$wsId:" + untrusted
            .sortedBy { it.dirRelPath }
            .joinToString("|") { "${it.dirRelPath}:${it.sha256}:${it.isTampered}" }
    }
    if (dismissedKey == fpKey && !reviewOpen) return

    WorkspaceProjectSkillsBannerBar(
        untrustedSkills = untrusted,
        onReview = {
            trustError = null
            reviewOpen = true
        },
        onDismiss = { dismissedKey = fpKey },
        modifier = modifier,
    )

    if (reviewOpen) {
        WorkspaceProjectSkillsReviewDialog(
            untrustedSkills = untrusted,
            trustingPath = trustingPath,
            errorMessage = trustError,
            onKeepBlocked = { if (trustingPath == null) reviewOpen = false },
            onReadSkillFile = { dirRelPath, file -> workspaceRepo.readProjectSkillFile(wsId, dirRelPath, file) },
            onTrustSkill = { skill ->
                if (trustingPath != null || skill.sha256.isBlank()) return@WorkspaceProjectSkillsReviewDialog
                val nodeAtTrust = activeNodeId
                scope.launch {
                    trustingPath = skill.relPath
                    trustError = null
                    try {
                        val result = runSuspendCatching {
                            workspaceRepo.trustProjectSkill(wsId, skill.relPath, skill.sha256)
                        }.onFailure { err ->
                            MineLog.w("WorkspaceProjectSkillsGate", "信任项目技能失败: ws=$wsId path=${skill.relPath}", err)
                        }
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust) {
                            if (result.isSuccess) {
                                val updated = result.getOrNull()
                                if (updated != null && updated.trusted) {
                                    val next = skills.map { if (it.relPath == skill.relPath) updated else it }
                                    skills = next
                                    if (next.none { !it.trusted }) reviewOpen = false
                                } else {
                                    val reload = runSuspendCatching { workspaceRepo.inspectProjectSkills(wsId) }
                                        .onFailure { err ->
                                            MineLog.w("WorkspaceProjectSkillsGate", "刷新项目技能状态失败: ws=$wsId", err)
                                        }
                                    if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust) {
                                        reload.onSuccess { refreshed ->
                                            skills = refreshed
                                            if (refreshed.none { it.relPath == skill.relPath && it.trusted }) {
                                                trustError = "信任项目技能失败，该技能仍处于拦截状态"
                                            } else if (refreshed.none { !it.trusted }) {
                                                reviewOpen = false
                                            }
                                        }.onFailure { err ->
                                            val detail = err.message?.trim().orEmpty()
                                            trustError = if (detail.isEmpty()) "信任项目技能失败，请稍后重试" else "信任失败：$detail"
                                        }
                                    }
                                }
                            } else {
                                val detail = result.exceptionOrNull()?.message?.trim().orEmpty()
                                trustError = if (detail.isEmpty()) "信任项目技能失败，请稍后重试" else "信任失败：$detail"
                                runSuspendCatching { workspaceRepo.inspectProjectSkills(wsId) }
                                    .onFailure { err ->
                                        MineLog.w("WorkspaceProjectSkillsGate", "信任失败后刷新项目技能失败: ws=$wsId", err)
                                    }
                                    .onSuccess { refreshed ->
                                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust && refreshed.isNotEmpty()) {
                                            skills = refreshed
                                        }
                                    }
                            }
                        }
                    } finally {
                        if (selection?.activeNodeId?.value.orEmpty() == nodeAtTrust) {
                            trustingPath = null
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun WorkspaceProjectSkillsBannerBar(
    untrustedSkills: List<ProjectSkillStatus>,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasTampered = untrustedSkills.any { it.isTampered }
    val bannerSlot = if (hasTampered) SurfaceSlot.SnackbarError else SurfaceSlot.Card
    val bannerStyle = LocalSurfaceEngine.current.surface(bannerSlot, null)
    val contentColor = if (hasTampered) {
        MaterialTheme.textColors.danger
    } else {
        MaterialTheme.styleColors.colorScheme.onSurface
    }
    val headline = if (hasTampered) {
        "检测到工作区项目技能已变更（${untrustedSkills.size} 个），已重新拦截"
    } else {
        "检测到未信任的工作区项目技能（${untrustedSkills.size} 个），默认已拦截"
    }

    val bannerShape = LocalMioStyleKit.current.shapes.shapeFor(SkillBannerCorner)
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
                    .padding(start = SkillBannerPadH, end = Dimens.spacingXs, top = SkillBannerPadV, bottom = SkillBannerPadV),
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
                MioTextButton(onClick = onReview) {
                    Text(text = "审核", color = contentColor)
                }
                MioTextButton(onClick = onDismiss) {
                    Text(text = "忽略", color = contentColor)
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceProjectSkillsReviewDialog(
    untrustedSkills: List<ProjectSkillStatus>,
    trustingPath: String?,
    errorMessage: String? = null,
    onKeepBlocked: () -> Unit,
    onTrustSkill: (ProjectSkillStatus) -> Unit,
    onReadSkillFile: (suspend (dirRelPath: String, file: String) -> ProjectSkillFileContent)? = null,
) {
    val cardShape = LocalMioStyleKit.current.shapes.shapeFor(SkillCardCorner)
    val previewShape = LocalMioStyleKit.current.shapes.shapeFor(SkillPreviewCorner)
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset)
    MioAlertDialog(
        onDismissRequest = onKeepBlocked,
        title = { Text("审核工作区项目技能") },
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
                    text = "零信任默认拦截：信任整包指纹后，Agent 才能读取或调用对应项目技能。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
                untrustedSkills.forEach { skill ->
                    ProjectSkillAuditCard(
                        skill = skill,
                        busy = trustingPath == skill.relPath,
                        anyBusy = trustingPath != null,
                        cardStyle = cardStyle,
                        cardShape = cardShape,
                        previewShape = previewShape,
                        onReadSkillFile = onReadSkillFile,
                        onTrust = { onTrustSkill(skill) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            MioTextButton(onClick = onKeepBlocked, enabled = trustingPath == null) {
                Text("保持拦截")
            }
        },
    )
}

@Composable
private fun ProjectSkillAuditCard(
    skill: ProjectSkillStatus,
    busy: Boolean,
    anyBusy: Boolean,
    cardStyle: SurfaceStyle,
    cardShape: androidx.compose.ui.graphics.Shape,
    previewShape: androidx.compose.ui.graphics.Shape,
    onReadSkillFile: (suspend (dirRelPath: String, file: String) -> ProjectSkillFileContent)?,
    onTrust: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loadedFiles by remember(skill.dirRelPath, skill.sha256) {
        mutableStateOf<Map<String, ProjectSkillFileContent>>(emptyMap())
    }
    var loadingFile by remember(skill.dirRelPath, skill.sha256) { mutableStateOf<String?>(null) }
    var fileError by remember(skill.dirRelPath, skill.sha256) { mutableStateOf<String?>(null) }

    fun loadFile(file: String) {
        val reader = onReadSkillFile ?: return
        if (loadingFile != null) return
        scope.launch {
            loadingFile = file
            fileError = null
            val res = runSuspendCatching { reader(skill.dirRelPath, file) }
                .onFailure { err ->
                    MineLog.w("WorkspaceProjectSkillsGate", "读取项目技能文件失败: dir=${skill.dirRelPath} file=$file", err)
                }
            res.onSuccess { loaded ->
                loadedFiles = loadedFiles + (file to loaded)
            }.onFailure { err ->
                val detail = err.message?.trim().orEmpty()
                fileError = if (detail.isEmpty()) "读取文件 $file 失败" else "读取 $file 失败：$detail"
            }
            loadingFile = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(cardStyle, cardShape),
    ) {
        Column(
            modifier = Modifier.padding(SkillCardPad),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Text(
                text = skill.name.ifBlank { skill.dirRelPath },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.primary,
            )
            val codeFont = MaterialTheme.mioCodeFontFamily
            val previewStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, null)
            Text(
                text = skill.relPath,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = codeFont,
                color = MaterialTheme.textColors.secondary,
            )
            if (skill.isTampered) {
                Text(
                    text = "警告：技能内容指纹与上次信任记录不一致，请仔细核对后再放行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
            if (skill.sha256.isNotBlank()) {
                Text(
                    text = "SHA-256：${skill.sha256.take(24)}…",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = codeFont,
                    color = MaterialTheme.textColors.tertiary,
                )
            }
            val prevSha = skill.trustedSha256
            if (skill.isTampered && !prevSha.isNullOrBlank()) {
                Text(
                    text = "上次信任：${prevSha.take(24)}…",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = codeFont,
                    color = MaterialTheme.textColors.danger,
                )
            }
            if (skill.allowedTools.isNotEmpty()) {
                Text(
                    text = "声明工具：${skill.allowedTools.joinToString(", ")}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = codeFont,
                    color = MaterialTheme.styleColors.colorScheme.primary,
                )
            }
            if (skill.auxiliaryFiles.isNotEmpty()) {
                Text(
                    text = "附属文件：${skill.auxiliaryFiles.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = codeFont,
                    color = MaterialTheme.textColors.secondary,
                )
                if (onReadSkillFile != null) {
                    skill.auxiliaryFiles.forEach { auxFile ->
                        val loaded = loadedFiles[auxFile]
                        MioTextButton(
                            onClick = { loadFile(auxFile) },
                            enabled = loadingFile == null,
                        ) {
                            Text(if (loadingFile == auxFile) "加载中 $auxFile…" else "查看 $auxFile")
                        }
                        if (loaded != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .surface(previewStyle, previewShape),
                            ) {
                                Text(
                                    text = loaded.content.ifBlank { "（空文件）" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = codeFont,
                                    color = MaterialTheme.textColors.primary,
                                    modifier = Modifier.padding(SkillPreviewPad),
                                )
                            }
                        }
                    }
                }
            }
            if (!fileError.isNullOrBlank()) {
                Text(
                    text = fileError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
            val fullSkillMd = loadedFiles["SKILL.md"]
            val displayedPreview = fullSkillMd?.content ?: skill.contentPreview
            if (displayedPreview.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surface(previewStyle, previewShape),
                ) {
                    Text(
                        text = displayedPreview,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = codeFont,
                        color = MaterialTheme.textColors.primary,
                        modifier = Modifier.padding(SkillPreviewPad),
                    )
                }
            }
            if (skill.contentTruncated && fullSkillMd == null) {
                Text(
                    text = "预览已截断，完整内容请查看工作区文件",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.tertiary,
                )
                if (onReadSkillFile != null) {
                    MioTextButton(
                        onClick = { loadFile("SKILL.md") },
                        enabled = loadingFile == null,
                    ) {
                        Text(if (loadingFile == "SKILL.md") "加载中…" else "查看完整 SKILL.md")
                    }
                }
            }
            val hashUnverifiable = skill.sha256.isBlank()
            if (hashUnverifiable) {
                Text(
                    text = "无法校验指纹，请先排查符号链接或异常文件",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MioTextButton(onClick = onTrust, enabled = !anyBusy && !hashUnverifiable) {
                    Text(if (busy) "信任中…" else "信任此技能")
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun WorkspaceProjectSkillsBannerPreview() {
    MioTheme {
        WorkspaceProjectSkillsBannerBar(
            untrustedSkills = listOf(
                ProjectSkillStatus(
                    name = "deploy-check",
                    relPath = ".agents/skills/deploy-check/SKILL.md",
                    dirRelPath = ".agents/skills/deploy-check",
                    sha256 = "abcdef1234567890",
                    trustedSha256 = "0000000000000000",
                    allowedTools = listOf("shell_exec"),
                ),
            ),
            onReview = {},
            onDismiss = {},
            modifier = Modifier.padding(vertical = Dimens.spacingM),
        )
    }
}
