package com.mine.mio.core.assembly

import com.mine.mio.core.automation.engine.AutomationExecutionConfig
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.command.SkillSlashCommandProvider
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.harness.HarnessManifest
import com.mine.mio.core.domain.harness.mount
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.plugin.PluginAgentHookBridge
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginSlashCommandBridge
import com.mine.mio.core.repository.generation.VideoTasks
import com.mine.mio.core.runtime.BuiltinSlashCommands
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.RuntimeBackgroundDelivery
import com.mine.mio.core.runtime.SubagentSupervisor
import com.mine.mio.core.runtime.UnifiedSignalBridge
import com.mine.mio.core.tools.ToolPolicyRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin
import org.koin.core.qualifier.Qualifier

// 出厂默认钩子管道与统一斜杠命令注册表装配辅助（从 SharedAgentRuntimeModule 拆出守 400 行提醒线）。
internal fun buildDefaultSlashCommandRegistry(
    koin: Koin,
    localQualifier: Qualifier? = null,
): SlashCommandRegistry =
    SlashCommandRegistry().apply {
        BuiltinSlashCommands.registerAll(
            registry = this,
            models = koin.get(localQualifier),
            messages = koin.get(localQualifier),
            assistants = koin.get(localQualifier),
            permissions = koin.get(localQualifier),
            contextBudget = koin.get(),
            skills = koin.get(localQualifier),
            enabledPluginCount = {
                koin.getOrNull<PluginManager>()?.plugins?.value?.count { it.enabled } ?: 0
            },
            contextViews = koin.getOrNull(),
            workspaceTrust = koin.getOrNull(),
        )
        registerProvider(SkillSlashCommandProvider(koin.get(localQualifier)))
    }

// 通过声明式 HarnessManifest 挂载全部内置管道插件；可按宿主/预设裁剪与整棵 dispose。
fun buildDefaultHarnessContext(
    koin: Koin,
    localQualifier: Qualifier? = null,
    manifest: HarnessManifest = defaultBuiltinHarnessManifest(),
): HarnessContext =
    HarnessContext.root(id = "mio-runtime", pipelineRegistry = TurnPipelineRegistry()).apply {
        koin.getOrNull<ToolPolicyRegistry>()?.let { provide(ToolPolicyRegistry.SERVICE_KEY, it) }
        provide(AutomationExecutionConfig.SERVICE_KEY, koin.getOrNull<AutomationExecutionConfig>() ?: AutomationExecutionConfig())
        mount(buildBuiltinHarnessCatalog(koin, localQualifier), manifest)
    }

// 三端共享插件运行时桥激活唯一入口（Android 嵌入式 / Android Server / Windows·Linux 桌面节点共用，消灭启动漂移）。
fun activatePluginBridges(koin: Koin) {
    koin.get<PluginAgentHookBridge>()
    koin.get<PluginSlashCommandBridge>()
    koin.get<PluginDaemonRunner>()
    koin.get<UnifiedSignalBridge>()
}

// 无头节点（Desktop / Android Server）统一运行时激活入口：后台投递、插件桥、子代理监督、自动化与媒体队列。
suspend fun activateHeadlessRuntime(
    koin: Koin,
    onExtraIoReady: (CoroutineScope) -> Unit = {},
) {
    koin.get<RuntimeBackgroundDelivery>()
    activatePluginBridges(koin)
    koin.get<SubagentSupervisor>().start(koin.get<MioCoreScopes>().runtimeScope)
    koin.get<AutomationOrchestrator>().reconcileDeliveries()
    koin.get<TimeTriggerEngine>().start()
    koin.get<AutomationOrchestrator>().evaluateRoundsColdStart()
    val ioScope = koin.get<MioCoreScopes>().ioScope
    onExtraIoReady(ioScope)
    ioScope.launch {
        runSuspendCatching { koin.get<ComfyImageJobs>().run() }
            .onFailure { MineLog.w("SharedPipelineSetup", "后台 ComfyImageJobs 异常退出", it) }
    }
    ioScope.launch { runHeadlessVideoQueue(koin.get<VideoTasks>()) }
}

internal suspend fun runHeadlessVideoQueue(queue: VideoTasks) {
    while (currentCoroutineContext().isActive) {
        try {
            val due = queue.next.first()
            if (due == null) {
                queue.next.first { it != null }
                continue
            }
            val wait = due - System.currentTimeMillis()
            when {
                MaintenanceGate.isActive() -> delay(5_000L)
                wait > 0 -> withTimeoutOrNull(wait) { queue.next.first { it != due } }
                else -> queue.processDue(online = true)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Throwable) {
            MineLog.w("SharedPipelineSetup", "后台视频队列轮询异常，10s 后重试", err)
            delay(10_000L)
        }
    }
}
