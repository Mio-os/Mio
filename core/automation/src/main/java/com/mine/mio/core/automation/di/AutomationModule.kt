package com.mine.mio.core.automation.di

import com.mine.mio.core.automation.engine.AutomationChildEngine
import com.mine.mio.core.automation.engine.AutomationEventBus
import com.mine.mio.core.automation.engine.AutomationExecutionConfig
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.session.SessionTurnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 自动化模块装配：事件总线 + 子代理执行体 + 编排器 + 时间触发引擎。
// localQualifier 非空时（Android 侧传入 named("local_backend")），本地定时/编排器固定绑定本机库。
fun automationModule(
    localQualifier: Qualifier? = null,
    managedScope: (Scope.() -> CoroutineScope)? = null,
): Module = module {
    single { AutomationExecutionConfig() }
    single {
        val busScope = managedScope?.invoke(this)
            ?: CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        AutomationEventBus(busScope)
    }
    single<com.mine.mio.core.domain.automation.RoundAutomation> {
        com.mine.mio.core.automation.engine.RoundAutomationEngine(
            get(localQualifier), get(localQualifier), get(localQualifier), get(localQualifier),
            get(localQualifier), get(localQualifier), get(localQualifier), get(localQualifier),
            lazy { getKoin().get() }, lazy { getKoin().get(localQualifier) }, lazy { getKoin().get() }, get(),
            get(localQualifier), get(localQualifier), get(),
            lazy { getKoin().getOrNull<com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry>() },
            executionConfig = get(),
            scope = managedScope?.invoke(this) ?: CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
    }
    // domain 端口别名：feature 层（chat）/app 壳只发事件，不引 core:automation 内部件
    single<com.mine.mio.core.domain.automation.AutomationEventPort> { get<AutomationEventBus>() }
    single { com.mine.mio.core.automation.engine.AutomationDeliverBus() }
    single {
        AutomationChildEngine(
            sessionRepo = get(localQualifier),
            forkRepo = get(localQualifier),
            turns = lazy { getKoin().get<SessionTurnService>() },
        )
    }
    single {
        AutomationOrchestrator(
            taskRepo = get<AutomationRepository>(localQualifier),
            childEngine = get(),
            eventBus = get(),
            deliverBus = get(),
            sessionRepo = get(localQualifier),
            assistantRepo = get(localQualifier),
            forks = get(localQualifier),
            messageRepo = get(localQualifier),
            presets = get(localQualifier),
            deliveryLedger = get(),
            turns = lazy { getKoin().get() },
            scope = managedScope?.invoke(this) ?: CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single<com.mine.mio.core.domain.automation.ManualAutomation>(org.koin.core.qualifier.named("local_backend")) { get<AutomationOrchestrator>() }
    single<com.mine.mio.core.domain.automation.ManualAutomation> { get<AutomationOrchestrator>() }
    single<com.mine.mio.core.domain.automation.AutomationResultNotices>(org.koin.core.qualifier.named("local_backend")) { get<com.mine.mio.core.automation.engine.AutomationDeliverBus>() }
    single<com.mine.mio.core.domain.automation.AutomationResultNotices> { get<com.mine.mio.core.automation.engine.AutomationDeliverBus>() }
    // 时间触发引擎：周期 tick 扫到期任务 → 委托编排器派发
    single {
        TimeTriggerEngine(
            taskRepo = get<AutomationRepository>(localQualifier),
            onFire = { task -> get<AutomationOrchestrator>().runScheduled(task) },
            onDeliveryDue = { task, next, fired -> get<AutomationOrchestrator>().runScheduledDelivery(task, next, fired) },
            executionConfig = get(),
        )
    }
}

val automationModule: Module
    get() = automationModule(localQualifier = null)
