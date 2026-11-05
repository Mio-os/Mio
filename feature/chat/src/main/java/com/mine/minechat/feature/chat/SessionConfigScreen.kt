package com.mine.minechat.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.feature.chat.composer.CompressDetailBody
import com.mine.minechat.feature.chat.composer.InjectDetailBody
import com.mine.minechat.feature.chat.composer.PromptModeViewModel
import com.mine.minechat.feature.chat.composer.RunModeDetailBody
import com.mine.minechat.feature.chat.composer.RunModeViewModel
import com.mine.minechat.feature.chat.composer.ToolsDetailBody
import com.mine.minechat.feature.chat.navigation.SessionConfigTarget
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 会话配置整页（配置盒菜单四路：工具/绑定(注入)/执行模式/压缩）。
// 工具内容经 app 薄壳以 slot 注入（工具正文住 feature:tools，本页不得 import）。
@Composable
fun SessionConfigScreen(
    target: SessionConfigTarget,
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    onBack: () -> Unit,
) {
    when (target) {
        SessionConfigTarget.Tools -> ToolsPageHost(toolsContent = toolsContent, onBack = onBack)
        SessionConfigTarget.Inject -> InjectPageHost(onBack = onBack)
        SessionConfigTarget.RunMode -> RunModePageHost(onBack = onBack)
        SessionConfigTarget.Compress -> CompressPageHost(onBack = onBack)
    }
}

// 工具页：生效快照作 VM 流首帧兜底，正文 = 本地工具内容。
@Composable
private fun ToolsPageHost(
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    onBack: () -> Unit,
) {
    val promptMode: PromptModeViewModel = koinViewModel()
    val config by promptMode.effectiveConfig.collectAsStateWithLifecycle()
    SettingsPage(title = stringResource(R.string.chat_config_tools), onBack = onBack) {
        ToolsDetailBody(content = { tab -> toolsContent(tab, config) })
    }
}

// 注入页：数据 = 本会话快照，写经 PromptModeViewModel 分流。
@Composable
private fun InjectPageHost(onBack: () -> Unit) {
    val vm: PromptModeViewModel = koinViewModel()
    val config by vm.effectiveConfig.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val books by vm.worldBooks.collectAsStateWithLifecycle()
    val regexes by vm.regexScripts.collectAsStateWithLifecycle()
    SettingsPage(title = stringResource(R.string.chat_config_binding), onBack = onBack) {
        InjectDetailBody(
            config = config,
            presets = presets,
            worldBooks = books,
            regexScripts = regexes,
            onSelectMode = vm::select,
            onSelectPreset = vm::selectPreset,
            onSelectWorldBook = vm::selectWorldBook,
            onClearWorldBook = vm::clearWorldBook,
            onSelectRegex = vm::selectRegex,
            onClearRegex = vm::clearRegex,
        )
    }
}

// 执行模式页：读/写 runMode/flowId（RunModeViewModel 分流）。
@Composable
private fun RunModePageHost(onBack: () -> Unit) {
    val vm: RunModeViewModel = koinViewModel()
    val config by vm.effectiveConfig.collectAsStateWithLifecycle()
    val flows by vm.flows.collectAsStateWithLifecycle()
    SettingsPage(title = stringResource(R.string.chat_config_runmode), onBack = onBack) {
        RunModeDetailBody(
            config = config,
            flows = flows,
            onSelectMode = vm::select,
            onSelectFlow = vm::selectFlow,
            onClearFlow = vm::clearFlow,
        )
    }
}

// 压缩页：模型/参数写经 ChatGenerationHost（与聊天页同一宿主），手动压缩回音走全局提示条。
@Composable
private fun CompressPageHost(onBack: () -> Unit) {
    val host: ChatGenerationHost = koinInject()
    val promptMode: PromptModeViewModel = koinViewModel()
    val config by promptMode.effectiveConfig.collectAsStateWithLifecycle()
    val modelRepo: ModelRepository = koinInject()
    val models by modelRepo.models.collectAsStateWithLifecycle(
        initialValue = remember { modelRepo.modelsSnapshot() },
    )
    // 聊天页被本页压住时其事件收集器不在线 ⇒ 本页在场期间由这里接手压缩回音
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(host) { host.errorEvents.collect { snackbar.show(it, AppSnackbarType.Error) } }
    LaunchedEffect(host) { host.noticeEvents.collect { snackbar.show(it) } }
    SettingsPage(title = stringResource(R.string.chat_config_compress), onBack = onBack) {
        CompressDetailBody(
            compressModelId = config?.compressModelId.orEmpty(),
            compressModels = models.chatSelectable(),
            ratio = config?.compressRatio ?: DEFAULT_COMPRESS_RATIO,
            keepPercent = config?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
            // modelReady：快照键直判（compressModelId 非空）≡ TaskModelResolver.compressModelId 口径（globalDefault 恒空）
            modelReady = config?.compressModelId?.isNotBlank() == true,
            onCompressModelChange = host::onCompressModelChange,
            onParamsChange = host::onCompressParamsChange,
            onCompressNow = host::onCompressNow,
        )
    }
}
