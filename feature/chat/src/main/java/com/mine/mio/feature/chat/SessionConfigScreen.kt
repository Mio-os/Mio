package com.mine.mio.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.mio.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.feature.chat.composer.CompressDetailBody
import com.mine.mio.feature.chat.composer.InjectDetailBody
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import com.mine.mio.feature.chat.composer.RunModeDetailBody
import com.mine.mio.feature.chat.composer.rememberCompressModelItem
import com.mine.mio.feature.chat.composer.rememberFlowBindingItem
import com.mine.mio.feature.chat.composer.ToolsDetailBody
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 会话配置整页（配置盒菜单四路：工具/绑定(注入)/执行模式/压缩）。
// 工具内容经 app 薄壳以 slot 注入（工具正文住 feature:tools，本页不得 import）。
// fallbackConfig = 配置盒点击瞬间的生效快照：本页 VM 流未回期间兜底，首帧即终态。
@Composable
fun SessionConfigScreen(
    route: SessionConfigRoute,
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    onOpenStep: (com.mine.mio.feature.chat.navigation.InterventionStepRoute, SessionConfig) -> Unit,
    fallbackConfig: SessionConfig? = null,
    onBack: () -> Unit,
    resourceBindings: @Composable (SessionConfig?, CardGroupScope.() -> Unit, CardGroupScope.() -> Unit) -> Unit,
) {
    when (route.target) {
        SessionConfigTarget.Intervention -> RunInterventionScreen(route.owner, fallbackConfig, onOpenStep, onBack)
        SessionConfigTarget.Tools -> ToolsPageHost(toolsContent, fallbackConfig, onBack)
        SessionConfigTarget.Inject -> InjectPageHost(route.owner, fallbackConfig, onBack, resourceBindings)
        SessionConfigTarget.RunMode -> RunModePageHost(route.owner, fallbackConfig, onBack)
        SessionConfigTarget.Compress -> CompressPageHost(route.owner, fallbackConfig, onBack)
    }
}

// 工具页：宿主快照即首帧正文；真值流在 slot 内的 SessionLocalToolsViewModel，到场即接管。
@Composable
private fun ToolsPageHost(
    toolsContent: @Composable (Int, SessionConfig?) -> Unit,
    fallbackConfig: SessionConfig?,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.chat_config_tools), onBack = onBack) {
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
    val config = rememberSessionConfig(owner)
    val presets by vm.presets.collectAsStateWithLifecycle()
    val bookOptions = remember(owner.assistantId) { vm.worldBooks(owner.assistantId) }
    val books by bookOptions.collectAsStateWithLifecycle(initialValue = emptyList())
    val regexes by vm.regexScripts.collectAsStateWithLifecycle()
    val shown = config ?: fallbackConfig
    val flows by vm.flows.collectAsStateWithLifecycle()
    val modelRepo: ModelRepository = koinInject()
    val models by modelRepo.models.collectAsStateWithLifecycle(
        initialValue = remember(modelRepo) { modelRepo.modelsSnapshot() },
    )
    SettingsPage(title = stringResource(R.string.chat_config_binding), onBack = onBack) {
        InjectDetailBody(
            config = shown,
            presets = presets,
            worldBooks = books,
            regexScripts = regexes.filter { it.ownerAssistantId == null || it.ownerAssistantId == owner.assistantId },
            onSelectPreset = { vm.selectPreset(owner, it) },
            onSelectWorldBook = { vm.selectWorldBook(owner, it) },
            onClearWorldBook = { vm.clearWorldBook(owner) },
            onSelectRegex = { vm.selectRegex(owner, it) },
            onClearRegex = { vm.clearRegex(owner) },
        )
        val callItem = rememberCompressModelItem(shown?.compressModelId.orEmpty(), models.chatSelectable()) {
            vm.selectCompressModel(owner, it)
        }
        val agentItem = rememberFlowBindingItem(shown?.flowId.orEmpty(), flows) { vm.selectFlow(owner, it) }
        resourceBindings(shown, callItem, agentItem)
    }
}

@Composable
private fun RunModePageHost(owner: SessionConfigOwner, fallbackConfig: SessionConfig?, onBack: () -> Unit) {
    val vm: SessionConfigViewModel = koinViewModel()
    val config = rememberSessionConfig(owner)
    SettingsPage(title = stringResource(R.string.chat_config_runmode), onBack = onBack) {
        RunModeDetailBody(config = config ?: fallbackConfig, onSelectMode = { vm.selectRunMode(owner, it) })
    }
}

// 配置写入沿用会话配置用例；手动压缩交会话宿主执行并回送提示条。
@Composable
private fun CompressPageHost(owner: SessionConfigOwner, fallbackConfig: SessionConfig?, onBack: () -> Unit) {
    val scopedHosts: ChatScopedHostFactory = koinInject()
    val host = scopedHosts.find(owner.sessionId) ?: koinInject<ChatGenerationHost>()
    val vm: SessionConfigViewModel = koinViewModel()
    val config = rememberSessionConfig(owner)
    // 聊天页被本页压住时其事件收集器不在线 ⇒ 本页在场期间由这里接手压缩回音
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(host) { host.errorEvents.collect { snackbar.show(it, AppSnackbarType.Error) } }
    LaunchedEffect(host) { host.noticeEvents.collect { snackbar.show(it, AppSnackbarType.Success) } }
    val shown = config ?: fallbackConfig
    SettingsPage(title = stringResource(R.string.chat_config_compress), onBack = onBack) {
        CompressDetailBody(
            precompact = shown?.compressPrecompact ?: true,
            triggerPercent = shown?.compressTriggerPercent ?: com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT,
            keepPercent = shown?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
            ratio = shown?.compressRatio ?: DEFAULT_COMPRESS_RATIO,
            onPrecompactChange = { vm.setCompressPrecompact(owner, it) },
            onTriggerChange = { vm.setCompressTrigger(owner, it) },
            onKeepChange = { vm.setCompressKeep(owner, it) },
            onRatioChange = { vm.setCompressRatio(owner, it) },
            onCompressNow = { host.onCompressNow(owner.sessionId) },
        )
    }
}
