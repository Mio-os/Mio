package com.mine.mio.core.automation.di

import com.mine.mio.core.automation.engine.AutomationChildEngine
import com.mine.mio.core.automation.engine.AutomationEventBus
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.session.SessionTurnService
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

// 自动化模块装配（2026-11-09 v2）：事件总线（= domain 端口实现）+ 子代理执行体（主管线一轮）+
// 编排器（时间面到期回调 + 轮次面 turn_finished 评估）+ 时间触发引擎。
// localQualifier 非空时（Android 侧传入 named("local_backend")），本地定时/编排器固定绑定本机库，
// 杜绝切到远端节点后手机端定时引擎串线轮询或误操作远端任务。
// ⚠ turns 必须 Lazy：SessionTurnService → HeadlessTurnRunner → ChatGenerationHost →（构造期）
// ToolCatalog → AgentRunTool(turns) 是真实构造环，eager 解析冷启动 StackOverflow（同 MemoryModule 纪律）。
fun automationModule(localQualifier: Qualifier? = null): Module = module {
    single { AutomationEventBus() }
    single<com.mine.mio.core.domain.automation.RoundAutomation> {
        com.mine.mio.core.automation.engine.RoundAutomationEngine(
            get(localQualifier), get(localQualifier), get(localQualifier), get(localQualifier),
            get(localQualifier), get(localQualifier), get(localQualifier), get(localQualifier),
            lazy { getKoin().get() }, lazy { getKoin().get() }, lazy { getKoin().get() }, get(),
            get(localQualifier), get(localQualifier), get(),
            lazy { getKoin().getOrNull<com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry>() },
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
        )
    }
    single<com.mine.mio.core.domain.automation.ManualAutomation>(org.koin.core.qualifier.named("local_backend")) { get<AutomationOrchestrator>() }
    single<com.mine.mio.core.domain.automation.ManualAutomation> { get<AutomationOrchestrator>() }
    single<com.mine.mio.core.domain.automation.AutomationResultNotices>(org.koin.core.qualifier.named("local_backend")) { get<com.mine.mio.core.automation.engine.AutomationDeliverBus>() }
    single<com.mine.mio.core.domain.automation.AutomationResultNotices> { get<com.mine.mio.core.automation.engine.AutomationDeliverBus>() }
    // 时间触发引擎：30s tick 扫到期任务 → 委托编排器派发
    single {
        TimeTriggerEngine(
            taskRepo = get<AutomationRepository>(localQualifier),
            onFire = { task -> get<AutomationOrchestrator>().runScheduled(task) },
            onDeliveryDue = { task, next, fired -> get<AutomationOrchestrator>().runScheduledDelivery(task, next, fired) },
        )
    }
}

val automationModule: Module
    get() = automationModule(localQualifier = null)
