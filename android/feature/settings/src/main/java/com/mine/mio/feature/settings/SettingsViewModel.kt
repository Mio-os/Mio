package com.mine.mio.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.diagnostics.UiProbeController
import com.mine.mio.core.designsystem.diagnostics.UiProbeState
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.log.MineLog
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val nodeStateFlow: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    val currentActiveNodeId: String get() = nodeStateFlow.value.activeNodeId

    private val nodeBackgroundErrorFlow = MutableStateFlow<String?>(null)
    private var nodeOpacityJob: Job? = null
    private val nodeBgJobs = mutableSetOf<Job>()

    init {
        var trackedNodeId = nodeStateFlow.value.activeNodeId
        viewModelScope.launch {
            nodeStateFlow
                .map { it.activeNodeId }
                .distinctUntilChanged()
                .collect { nextNodeId ->
                     if (nextNodeId != trackedNodeId) {
                         trackedNodeId = nextNodeId
                         nodeOpacityJob?.cancel()
                         nodeOpacityJob = null
                         nodeBgJobs.toList().forEach { it.cancel() }
                         nodeBgJobs.clear()
                         nodeBackgroundErrorFlow.value = null
                     }
                }
        }
    }

    private val visualSlice = combine(
        settingsRepository.themeSettings,
        settingsRepository.effectSettings,
        settingsRepository.fontSettings,
        settingsRepository.chatBackgroundSettings,
        settingsRepository.nodeBackground.onStart { emit(settingsRepository.nodeBackgroundSnapshot()) },
    ) { theme, effect, font, bg, nodeBg -> VisualSlice(theme, effect, font, bg, nodeBg) }

    val uiState: StateFlow<SettingsUiState> = combine(
        visualSlice,
        settingsRepository.preferenceSettings,
        nodeStateFlow,
        nodeBackgroundErrorFlow,
    ) { visual, preference, node, nodeBgErr ->
        buildUiState(
            theme = visual.theme,
            effect = visual.effect,
            font = visual.font,
            background = visual.background,
            nodeBackground = visual.nodeBackground,
            preference = preference,
            node = node,
            nodeBgErr = nodeBgErr,
        )
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = buildUiState(
                theme = settingsRepository.themeSettingsSnapshot(),
                effect = settingsRepository.effectSettingsSnapshot(),
                font = settingsRepository.fontSettingsSnapshot(),
                background = settingsRepository.chatBackgroundSettingsSnapshot(),
                nodeBackground = settingsRepository.nodeBackgroundSnapshot(),
                preference = settingsRepository.preferenceSettingsSnapshot(),
                node = nodeStateFlow.value,
                nodeBgErr = nodeBackgroundErrorFlow.value,
            ),
        )

    private fun buildUiState(
        theme: ThemeSettings,
        effect: EffectSettings,
        font: FontSettings,
        background: ChatBackgroundSettings,
        nodeBackground: NodeBackground,
        preference: PreferenceSettings,
        node: ActiveServerState,
        nodeBgErr: String?,
    ): SettingsUiState {
        @Suppress("DEPRECATION")
        val activeSurface = effect.activeSurfacePack()
        @Suppress("DEPRECATION")
        val surfaceCustomized = effect.isActiveSurfaceCustomized()
        return SettingsUiState(
            colorMode = theme.colorMode,
            themeId = theme.themeId,
            dynamicColor = theme.dynamicColor,
            customThemes = theme.customThemes,
            fontGroupId = font.fontGroupId,
            customFontGroups = font.customFontGroups,
            fontSize = font.fontSize,
            fontWeight = font.fontWeight,
            chatBackground = background,
            nodeBackground = nodeBackground,
            nodeBackgroundError = nodeBgErr,
            avatarSurge = effect.avatarSurge,
            messageAnimation = effect.messageAnimation,
            styleKitId = effect.styleKitId,
            styleTuningByStyleKit = effect.tuningByStyleKit,
            activeSurfaceRecipe = activeSurface,
            isSurfaceCustomized = surfaceCustomized,
            sidebarMode = effect.sidebarMode,
            scrollBounce = effect.scrollBounce,
            markdown = preference.markdown,
            latex = preference.latex,
            mermaid = preference.mermaid,
            html = preference.html,
            autoScroll = preference.autoScroll,
            pinUserMessage = preference.pinUserMessage,
            haptic = preference.haptic,
            navButton = preference.navButton,
            restoreLastSession = preference.restoreLastSession,
            liveUpdateNotification = preference.liveUpdateNotification,
            userAvatar = preference.userAvatar,
            messageBubble = preference.messageBubble,
            assistantHeader = preference.assistantHeader,
            dateTime = preference.dateTime,
            tokenStats = preference.tokenStats,
            httpBody = preference.httpBody,
            showKnowledge = node.hasCapability("knowledge"),
            showSkills = node.hasCapability("skills"),
            showMemory = node.hasCapability("memory"),
            showAutomation = node.hasCapability("automation") || node.hasCapability("flows"),
            showWorkEnv = node.hasCapability("workenv"),
            showNodeSecurity = node.isRemote,
        )
    }

    fun onColorModeSelect(mode: ColorMode) {
        viewModelScope.launch {
            settingsRepository.setColorMode(mode)
        }
    }

    fun onThemeIdSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setThemeId(id)
        }
    }

    fun onFontGroupSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setFontGroupId(id)
        }
    }

    fun onFontSizeSelect(size: Int) {
        viewModelScope.launch {
            settingsRepository.setFontSize(size)
        }
    }

    fun onFontWeightSelect(weight: Int) {
        viewModelScope.launch {
            settingsRepository.setFontWeight(weight)
        }
    }

    fun onDynamicColorToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicColor(enabled)
        }
    }

    // 滚动回弹开关：只写仓库，真值经 effectSettings 流回流
    fun onScrollBounceToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScrollBounce(enabled)
        }
    }

    fun onAvatarSurgeToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAvatarSurge(enabled)
        }
    }

    fun onMessageAnimationToggle(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setMessageAnimation(enabled)
        }
    }

    fun onStyleKitSelect(id: String) {
        viewModelScope.launch {
            settingsRepository.setStyleKitId(id)
        }
    }

    fun onUpdateStyleTuning(key: String, value: StyleTuningValue) {
        viewModelScope.launch {
            val kitId = EffectSettings.normalizeStyleKitId(settingsRepository.effectSettings.first().styleKitId)
            settingsRepository.setStyleTuningValue(kitId, key, value)
        }
    }

    fun onResetStyleTuning() {
        viewModelScope.launch {
            val kitId = EffectSettings.normalizeStyleKitId(settingsRepository.effectSettings.first().styleKitId)
            settingsRepository.resetStyleTuning(kitId)
        }
    }

    fun onStyleSurfacePresetSelect(presetId: String) {
        viewModelScope.launch {
            settingsRepository.selectStyleSurfacePreset(presetId)
        }
    }

    fun onUpdateStyleSurface(recipe: SurfacePackRecipe) {
        viewModelScope.launch {
            settingsRepository.updateStyleSurface(recipe)
        }
    }

    fun onResetStyleSurface() {
        viewModelScope.launch {
            settingsRepository.resetStyleSurface()
        }
    }

    fun onSidebarModeSelect(mode: SidebarMode) {
        viewModelScope.launch {
            settingsRepository.setSidebarMode(mode)
        }
    }

    fun onMarkdownToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMarkdown(enabled) }
    }

    fun onLatexToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLatex(enabled) }
    }

    fun onMermaidToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMermaid(enabled) }
    }

    fun onHtmlToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHtml(enabled) }
    }

    fun onAutoScrollToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoScroll(enabled) }
    }

    fun onPinUserMessageToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setPinUserMessage(enabled) }
    }

    fun onHapticToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHaptic(enabled) }
    }

    fun onNavButtonToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNavButton(enabled) }
    }

    fun onRestoreLastSessionToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRestoreLastSession(enabled) }
    }

    fun onLiveUpdateNotificationToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLiveUpdateNotification(enabled) }
    }

    fun onUserAvatarToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUserAvatar(enabled) }
    }

    fun onMessageBubbleToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMessageBubble(enabled) }
    }

    fun onAssistantHeaderSelect(display: AssistantHeaderDisplay) {
        viewModelScope.launch { settingsRepository.setAssistantHeader(display) }
    }

    fun onDateTimeToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDateTime(enabled) }
    }

    fun onTokenStatsToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTokenStats(enabled) }
    }

    val uiProbeState: StateFlow<UiProbeState> = UiProbeController.state

    fun onHttpBodyToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHttpBody(enabled) }
    }

    fun onUiPerfProbeToggle(enabled: Boolean) {
        UiProbeController.setUiPerf(enabled)
    }

    fun onScrollTraceProbeToggle(enabled: Boolean) {
        UiProbeController.setScrollTrace(enabled)
    }

    fun onAgentDebugProbeToggle(enabled: Boolean) {
        UiProbeController.setAgentDebug(enabled)
    }

    fun onExportUiProbeLogs(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        UiProbeController.exportTo(context, uri, onResult)
    }

    fun onClearUiProbeLogs() {
        UiProbeController.clear()
    }

    fun onDeleteCustomTheme(theme: CustomTheme) {
        viewModelScope.launch {
            settingsRepository.deleteCustomTheme(theme.id)
        }
    }

    // 新建或编辑自定义字体组（同 id 替换），保存后自动选中
    fun onSaveCustomFontGroup(group: CustomFontGroup) {
        viewModelScope.launch {
            val current = settingsRepository.fontSettings.first()
            val exists = current.customFontGroups.any { it.id == group.id }
            val newGroups = if (exists) {
                current.customFontGroups.map { if (it.id == group.id) group else it }
            } else {
                current.customFontGroups + group
            }
            settingsRepository.setCustomFontGroups(newGroups)
            settingsRepository.setFontGroupId(group.id)
        }
    }

    // 删除自定义字体组；删的是当前选中项则回退默认字体组
    fun onDeleteCustomFontGroup(group: CustomFontGroup) {
        viewModelScope.launch {
            val current = settingsRepository.fontSettings.first()
            settingsRepository.setCustomFontGroups(current.customFontGroups.filter { it.id != group.id })
            if (current.fontGroupId == group.id) {
                settingsRepository.setFontGroupId(FontSettings.DEFAULT_FONT_GROUP_ID)
            }
        }
    }

    fun onSelectBackground(path: String) {
        viewModelScope.launch { settingsRepository.setActiveBackground(path) }
    }

    fun onAddBackground(path: String) {
        viewModelScope.launch { settingsRepository.addBackground(path) }
    }

    fun onRemoveBackground(path: String) {
        viewModelScope.launch { settingsRepository.removeBackground(path) }
    }

    fun onGradientBackgroundToggle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseGradientBackground(enabled) }
    }

    fun onBackgroundOpacityChange(opacity: Float) {
        viewModelScope.launch { settingsRepository.setBackgroundOpacity(opacity) }
    }

    fun clearNodeBackgroundError() {
        nodeBackgroundErrorFlow.value = null
    }

    fun onFollowNodeBackgroundToggle(enabled: Boolean) {
        nodeBackgroundErrorFlow.value = null
        viewModelScope.launch { settingsRepository.setFollowNodeBackground(enabled) }
    }

    fun onNodeBackgroundModeSelect(mode: String) {
        runNodeBgMutation("切换云端背景模式失败") {
            settingsRepository.updateNodeBackground(mode = mode)
        }
    }

    fun onNodeBackgroundOpacityChange(opacity: Float) {
        nodeOpacityJob?.cancel()
        nodeOpacityJob = runNodeBgMutation("更新云端背景不透明度失败") {
            settingsRepository.updateNodeBackground(imageOpacity = opacity)
        }
    }

    fun onNodeBackgroundLockScreenToggle(enabled: Boolean) {
        runNodeBgMutation("更新锁屏壁纸展示设置失败") {
            settingsRepository.updateNodeBackground(showOnLockScreen = enabled)
        }
    }

    fun onUploadNodeBackgroundUri(
        context: Context,
        slot: NodeBackgroundSlot,
        uri: Uri,
        expectedNodeId: String? = null,
    ) {
        if (expectedNodeId != null && nodeStateFlow.value.activeNodeId != expectedNodeId) return
        val appContext = context.applicationContext
        runNodeBgMutation("上传云端壁纸失败") { originNodeId ->
            val tempFile = withContext(Dispatchers.IO) {
                val uploadDir = File(appContext.cacheDir, "node_bg_upload").apply { if (!exists()) mkdirs() }
                // 清理历史残留临时上传文件，避免异常中断或旋转后缓存无限增长
                uploadDir.listFiles()?.forEach { stale ->
                    if (stale.isFile && System.currentTimeMillis() - stale.lastModified() > STALE_TEMP_AGE_MS) {
                        stale.delete()
                    }
                }
                val ext = when (appContext.contentResolver.getType(uri)) {
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    "image/gif" -> "gif"
                    else -> "jpg"
                }
                val target = File(uploadDir, "bg_${System.currentTimeMillis()}_${System.nanoTime()}.$ext")
                try {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        com.mine.mio.core.model.copyStreamBoundedToFile(
                            input,
                            target,
                            MAX_BACKGROUND_UPLOAD_BYTES,
                            "云端壁纸",
                        )
                    } ?: throw IllegalArgumentException("无法读取所选图片文件")
                    target
                } catch (t: Throwable) {
                    runCatching { target.delete() }
                    throw t
                }
            }
            try {
                if (nodeStateFlow.value.activeNodeId != originNodeId) return@runNodeBgMutation
                settingsRepository.uploadNodeBackgroundImage(slot, tempFile.absolutePath)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { tempFile.delete() }
                }
            }
        }
    }

    fun onDeleteNodeBackground(slot: NodeBackgroundSlot) {
        runNodeBgMutation("清除云端壁纸失败") {
            settingsRepository.deleteNodeBackgroundImage(slot)
        }
    }

    private fun runNodeBgMutation(
        fallbackError: String,
        block: suspend (originNodeId: String) -> Unit,
    ): Job {
        val originNodeId = nodeStateFlow.value.activeNodeId
        nodeBackgroundErrorFlow.value = null
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            if (nodeStateFlow.value.activeNodeId != originNodeId) return@launch
            runSuspendCatching { block(originNodeId) }.onFailure { err ->
                if (nodeStateFlow.value.activeNodeId == originNodeId) {
                    MineLog.w(TAG, fallbackError, err)
                    nodeBackgroundErrorFlow.value = err.message?.takeIf { it.isNotBlank() } ?: fallbackError
                }
            }
        }
        nodeBgJobs.add(job)
        job.invokeOnCompletion { nodeBgJobs.remove(job) }
        job.start()
        return job
    }

    private data class VisualSlice(
        val theme: ThemeSettings,
        val effect: EffectSettings,
        val font: FontSettings,
        val background: ChatBackgroundSettings,
        val nodeBackground: NodeBackground = NodeBackground(),
    )

    private companion object {
        const val TAG = "SettingsViewModel"
        const val MAX_BACKGROUND_UPLOAD_BYTES = 16L * 1024L * 1024L
        const val STALE_TEMP_AGE_MS = 10L * 60L * 1000L
    }
}