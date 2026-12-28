package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.feature.chat.component.WorkspaceProjectSkillsReviewDialog
import com.mine.mio.feature.chat.composer.SessionSandboxSection
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.mio.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.feature.chat.composer.CompressDetailBody
import com.mine.mio.feature.chat.composer.InjectDetailBody
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import com.mine.mio.feature.chat.composer.rememberCompressModelItem
import com.mine.mio.feature.chat.composer.ToolsDetailBody
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import com.mine.mio.core.designsystem.theme.mioSpacing

// 会话配置整页（配置盒菜单四路：工具/绑定(注入)/执行模式/压缩）。
// 工具内容经 app 薄壳以 slot 注入（工具正文住 feature:tools，本页不得 import）。
// fallbackConfig = 配置盒点击瞬间的生效快照：本页 VM 流未回期间兜底，首帧即终态。
@Composable
fun SessionConfigScreen(
    route: SessionConfigRoute,
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    fallbackConfig: SessionConfig? = null,
    onBack: () -> Unit,
    resourceBindings: @Composable (SessionConfig?, CardGroupScope.() -> Unit, CardGroupScope.() -> Unit) -> Unit,
) {
    when (route.target) {
        SessionConfigTarget.Tools -> ToolsPageHost(route.owner, toolsContent, fallbackConfig, onBack)
        SessionConfigTarget.Inject -> InjectPageHost(route.owner, fallbackConfig, onBack, resourceBindings)
        SessionConfigTarget.Compress -> CompressPageHost(route.owner, fallbackConfig, onBack)
    }
}

@Composable
private fun DraftScopeNotice(draftOverrideCount: Int) {
    val text = if (draftOverrideCount > 0) {
        stringResource(R.string.chat_config_draft_modified_hint, draftOverrideCount)
    } else {
        stringResource(R.string.chat_config_draft_clean_hint)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.xs),
    )
}

@Composable
private fun SessionConfigScopeActions(
    owner: SessionConfigOwner,
    draftOverrideCount: Int,
    vm: SessionConfigViewModel,
    snackbar: AppSnackbarState,
) {
    val scope = rememberCoroutineScope()
    val savedWsDoneText = stringResource(R.string.chat_config_save_workspace_default_done)
    val resetDoneText = stringResource(R.string.chat_config_reset_workspace_done)
    if (owner.sessionId == null) {
        if (draftOverrideCount > 0) {
            MioTextButton(onClick = {
                scope.launch {
                    vm.promoteDraftToWorkspaceDefault(owner)
                        .onSuccess { promoted ->
                            if (promoted) snackbar.show(savedWsDoneText, AppSnackbarType.Success)
                        }
                        .onFailure { err ->
                            snackbar.show(err.message?.takeIf { it.isNotBlank() } ?: "设为工作区默认失败", AppSnackbarType.Error)
                        }
                }
            }) {
                Text(stringResource(R.string.chat_config_save_workspace_default))
            }
            MioTextButton(onClick = {
                scope.launch {
                    vm.resetToWorkspaceDefault(owner)
                        .onSuccess { snackbar.show(resetDoneText, AppSnackbarType.Success) }
                        .onFailure { err ->
                            snackbar.show(err.message?.takeIf { it.isNotBlank() } ?: "恢复默认失败", AppSnackbarType.Error)
                        }
                }
            }) {
                Text(stringResource(R.string.chat_config_reset_workspace))
            }
        }
    } else {
        MioTextButton(onClick = {
            scope.launch {
                vm.resetToWorkspaceDefault(owner)
                    .onSuccess { snackbar.show(resetDoneText, AppSnackbarType.Success) }
                    .onFailure { err ->
                        snackbar.show(err.message?.takeIf { it.isNotBlank() } ?: "恢复默认失败", AppSnackbarType.Error)
                    }
            }
        }) {
            Text(stringResource(R.string.chat_config_reset_workspace))
        }
    }
}

// 工具页：宿主快照即首帧正文；真值流在 slot 内的 SessionLocalToolsViewModel，到场即接管。
@Composable
private fun ToolsPageHost(
    owner: SessionConfigOwner,
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    fallbackConfig: SessionConfig?,
    onBack: () -> Unit,
) {
    val vm: SessionConfigViewModel = koinViewModel()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.errors.collect { snackbar.show(it, AppSnackbarType.Error) } }
    val draftOverrideCount by remember(vm, owner) { vm.observeDraftOverrideCount(owner) }
        .collectAsStateWithLifecycle(initialValue = 0)
    SettingsPage(
        title = stringResource(R.string.chat_config_tools),
        onBack = onBack,
        topBarActions = { SessionConfigScopeActions(owner, draftOverrideCount, vm, snackbar) },
    ) {
        if (owner.sessionId == null) DraftScopeNotice(draftOverrideCount)
        ToolsDetailBody(content = { tab -> toolsContent(tab, fallbackConfig) })
    }
}

// 绑定页按路由记录的会话读写；首帧用同一路由的配置快照兜底。
@Composable
private fun InjectPageHost(
    owner: SessionConfigOwner,
    fallbackConfig: SessionConfig?,
    onBack: () -> Unit,
    resourceBindings: @Composable (SessionConfig?, CardGroupScope.() -> Unit, CardGroupScope.() -> Unit) -> Unit,
) {
    val vm: SessionConfigViewModel = koinViewModel()
    val scopedHosts: ChatScopedHostFactory = koinInject()
    val host = scopedHosts.find(owner.sessionId) ?: koinInject<ChatGenerationHost>()
    val config = rememberSessionConfig(owner)
    val draftOverrideCount by remember(vm, owner) { vm.observeDraftOverrideCount(owner) }
        .collectAsStateWithLifecycle(initialValue = 0)
    val assistants by vm.assistants.collectAsStateWithLifecycle()
    val assistantId by remember(vm, owner) { vm.observeAssistantId(owner) }
        .collectAsStateWithLifecycle(initialValue = owner.assistantId)
    val presets by vm.presets.collectAsStateWithLifecycle()
    val regexes by vm.regexScripts.collectAsStateWithLifecycle()
    val serverState by vm.activeServerState.collectAsStateWithLifecycle()
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    val shown = config ?: fallbackConfig
    val activeWorkspaceId = shown?.workspaceId?.takeIf(String::isNotBlank)
        ?: owner.workspaceId.takeIf(String::isNotBlank).orEmpty()
    val modelRepo = koinInject<com.mine.mio.core.domain.api.MioApi>().chat.models
    val models by modelRepo.models.collectAsStateWithLifecycle(
        initialValue = remember(modelRepo) { modelRepo.modelsSnapshot() },
    )
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.errors.collect { snackbar.show(it, AppSnackbarType.Error) } }
    SettingsPage(
        title = stringResource(R.string.chat_config_binding),
        onBack = onBack,
        topBarActions = { SessionConfigScopeActions(owner, draftOverrideCount, vm, snackbar) },
    ) {
        if (owner.sessionId == null) DraftScopeNotice(draftOverrideCount)
        InjectDetailBody(
            config = shown,
            assistants = assistants,
            selectedAssistantId = assistantId,
            presets = presets,
            regexScripts = regexes.filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId },
            onSelectAssistant = { next ->
                host.onMountAssistant(next.ifBlank { null })
                if (owner.sessionId == null) vm.selectDraftAssistant(owner, next)
            },
            onSelectPreset = { vm.selectPreset(owner, it) },
            onSelectRegex = { vm.selectRegex(owner, it) },
            onClearRegex = { vm.clearRegex(owner) },
        )
        val callItem = rememberCompressModelItem(shown?.compressModelId.orEmpty(), models.chatSelectable()) {
            vm.selectCompressModel(owner, it)
        }
        resourceBindings(shown, callItem) {}
        SessionConfigSandboxAndSkillsHost(
            owner = owner,
            shown = shown,
            activeNodeId = activeNodeId,
            currentNodeId = { selection?.activeNodeId?.value.orEmpty() },
            activeWorkspaceId = activeWorkspaceId,
            serverState = serverState,
            vm = vm,
            snackbar = snackbar,
        )
    }
}

@Composable
internal fun SessionConfigSandboxAndSkillsHost(
    owner: SessionConfigOwner,
    shown: SessionConfig?,
    activeNodeId: String,
    currentNodeId: () -> String,
    activeWorkspaceId: String,
    serverState: com.mine.mio.core.domain.remote.ActiveServerState,
    vm: SessionConfigViewModel,
    snackbar: AppSnackbarState,
) {
    val latestWorkspaceId by rememberUpdatedState(activeWorkspaceId)
    val projectSkillsRevision by remember(vm) { vm.projectSkillsRevision }
        .collectAsStateWithLifecycle(initialValue = 0L)
    var hooksStatus by remember(activeNodeId, activeWorkspaceId) { mutableStateOf<WorkspaceHooksStatus?>(null) }
    var revokingHooks by remember(activeNodeId, activeWorkspaceId) { mutableStateOf(false) }
    var projectSkills by remember(activeNodeId, activeWorkspaceId) { mutableStateOf<List<ProjectSkillStatus>>(emptyList()) }
    var busySkillPath by remember(activeNodeId, activeWorkspaceId) { mutableStateOf<String?>(null) }
    var pendingReviewSkill by remember(activeNodeId, activeWorkspaceId) { mutableStateOf<ProjectSkillStatus?>(null) }
    var reviewTrustError by remember(activeNodeId, activeWorkspaceId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(activeNodeId, activeWorkspaceId, projectSkillsRevision) {
        val loadedHooks = if (activeWorkspaceId.isNotBlank()) vm.inspectWorkspaceHooks(activeWorkspaceId) else null
        val loadedSkills = if (activeWorkspaceId.isNotBlank()) vm.inspectProjectSkills(activeWorkspaceId) else emptyList()
        if (currentNodeId() == activeNodeId && latestWorkspaceId == activeWorkspaceId) {
            hooksStatus = loadedHooks
            projectSkills = loadedSkills
        }
    }
    SessionSandboxSection(
        config = shown,
        hasSandboxCap = serverState.hasCapability("sandbox"),
        sandboxBackend = serverState.sandboxBackend,
        sandboxReady = serverState.sandboxReady,
        hooksStatus = hooksStatus,
        revokingHooks = revokingHooks,
        projectSkills = projectSkills,
        busySkillPath = busySkillPath,
        onSandboxModeChange = { vm.setSandboxMode(owner, it) },
        onSandboxNetworkChange = { vm.setSandboxNetwork(owner, it) },
        onAutoCheckpointsChange = { vm.setAutoCheckpoints(owner, it) },
        onRevokeHooks = {
            if (activeWorkspaceId.isNotBlank() && !revokingHooks) {
                val nodeAtRevoke = activeNodeId
                val workspaceAtRevoke = activeWorkspaceId
                scope.launch {
                    revokingHooks = true
                    try {
                        val nextHooks = vm.revokeWorkspaceHooks(workspaceAtRevoke)
                        val refreshedSkills = if (nextHooks != null) vm.inspectProjectSkills(workspaceAtRevoke) else null
                        val sameCtx = currentNodeId() == nodeAtRevoke && latestWorkspaceId == workspaceAtRevoke
                        if (nextHooks != null && sameCtx) {
                            hooksStatus = nextHooks
                            if (refreshedSkills != null) projectSkills = refreshedSkills
                            snackbar.show("已撤销当前工作区钩子信任", AppSnackbarType.Success)
                        }
                    } finally {
                        if (currentNodeId() == nodeAtRevoke && latestWorkspaceId == workspaceAtRevoke) {
                            revokingHooks = false
                        }
                    }
                }
            }
        },
        onTrustProjectSkill = { skill ->
            if (activeWorkspaceId.isNotBlank() && busySkillPath == null) {
                reviewTrustError = null
                pendingReviewSkill = skill
            }
        },
        onRevokeProjectSkill = { skill ->
            if (activeWorkspaceId.isNotBlank() && busySkillPath == null) {
                val nodeAtAction = activeNodeId
                val workspaceAtAction = activeWorkspaceId
                scope.launch {
                    busySkillPath = skill.relPath
                    try {
                        val nextSkills = vm.revokeProjectSkill(workspaceAtAction, skill.relPath)
                        val sameCtx = currentNodeId() == nodeAtAction && latestWorkspaceId == workspaceAtAction
                        if (nextSkills != null && sameCtx) {
                            projectSkills = nextSkills
                            snackbar.show("已撤销项目技能 ${skill.name.ifBlank { skill.dirRelPath }} 的信任", AppSnackbarType.Success)
                        }
                    } finally {
                        if (currentNodeId() == nodeAtAction && latestWorkspaceId == workspaceAtAction) {
                            busySkillPath = null
                        }
                    }
                }
            }
        },
    )
    pendingReviewSkill?.let { reviewSkill ->
        WorkspaceProjectSkillsReviewDialog(
            untrustedSkills = listOf(reviewSkill),
            trustingPath = busySkillPath,
            errorMessage = reviewTrustError,
            onReadSkillFile = { dirRelPath, file -> vm.readProjectSkillFile(activeWorkspaceId, dirRelPath, file) },
            onKeepBlocked = {
                if (busySkillPath == null) {
                    pendingReviewSkill = null
                    reviewTrustError = null
                }
            },
            onTrustSkill = { skill ->
                if (activeWorkspaceId.isNotBlank() && busySkillPath == null && skill.sha256.isNotBlank()) {
                    val nodeAtAction = activeNodeId
                    val workspaceAtAction = activeWorkspaceId
                    scope.launch {
                        busySkillPath = skill.relPath
                        reviewTrustError = null
                        try {
                            val nextSkills = vm.trustProjectSkill(workspaceAtAction, skill.relPath, skill.sha256)
                            val sameCtx = currentNodeId() == nodeAtAction && latestWorkspaceId == workspaceAtAction
                            if (sameCtx) {
                                if (nextSkills != null) {
                                    projectSkills = nextSkills
                                    pendingReviewSkill = null
                                    reviewTrustError = null
                                    snackbar.show("已信任项目技能 ${skill.name.ifBlank { skill.dirRelPath }}", AppSnackbarType.Success)
                                } else {
                                    val refreshed = vm.inspectProjectSkills(workspaceAtAction)
                                    if (refreshed.isNotEmpty()) {
                                        projectSkills = refreshed
                                        refreshed.find { it.relPath == skill.relPath }?.let { pendingReviewSkill = it }
                                    }
                                    reviewTrustError = "信任项目技能失败，该技能仍处于拦截状态"
                                }
                            }
                        } finally {
                            if (currentNodeId() == nodeAtAction && latestWorkspaceId == workspaceAtAction) {
                                busySkillPath = null
                            }
                        }
                    }
                }
            },
        )
    }
}

// 配置写入沿用会话配置用例；手动压缩交会话宿主执行并回送提示条。
@Composable
private fun CompressPageHost(owner: SessionConfigOwner, fallbackConfig: SessionConfig?, onBack: () -> Unit) {
    val scopedHosts: ChatScopedHostFactory = koinInject()
    val host = scopedHosts.find(owner.sessionId) ?: koinInject<ChatGenerationHost>()
    val vm: SessionConfigViewModel = koinViewModel()
    val config = rememberSessionConfig(owner)
    val draftOverrideCount by remember(vm, owner) { vm.observeDraftOverrideCount(owner) }
        .collectAsStateWithLifecycle(initialValue = 0)
    // 聊天页被本页压住时其事件收集器不在线 ⇒ 本页在场期间由这里接手压缩回音
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.errors.collect { snackbar.show(it, AppSnackbarType.Error) } }
    LaunchedEffect(host) { host.errorEvents.collect { snackbar.show(it, AppSnackbarType.Error) } }
    LaunchedEffect(host) { host.noticeEvents.collect { snackbar.show(it, AppSnackbarType.Success) } }
    val shown = config ?: fallbackConfig
    SettingsPage(
        title = stringResource(R.string.chat_config_compress),
        onBack = onBack,
        topBarActions = { SessionConfigScopeActions(owner, draftOverrideCount, vm, snackbar) },
    ) {
        if (owner.sessionId == null) DraftScopeNotice(draftOverrideCount)
        CompressDetailBody(
            precompactPercent = shown?.compressPrecompactPercent ?: com.mine.mio.core.model.DEFAULT_COMPRESS_PRECOMPACT_PERCENT,
            triggerPercent = shown?.compressTriggerPercent ?: com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT,
            keepPercent = shown?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
            ratio = shown?.compressRatio ?: DEFAULT_COMPRESS_RATIO,
            onPrecompactChange = { vm.setCompressPrecompactPercent(owner, it) },
            onTriggerChange = { vm.setCompressTrigger(owner, it) },
            onKeepChange = { vm.setCompressKeep(owner, it) },
            onRatioChange = { vm.setCompressRatio(owner, it) },
            onCompressNow = { host.onCompressNow(owner.sessionId) },
        )
    }
}
