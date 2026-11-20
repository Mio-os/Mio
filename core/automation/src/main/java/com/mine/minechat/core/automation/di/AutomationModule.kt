package com.mine.minechat.core.automation.di

import com.mine.minechat.core.automation.engine.AutomationChildEngine
import com.mine.minechat.core.automation.engine.AutomationEventBus
import com.mine.minechat.core.automation.engine.AutomationOrchestrator
import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.automation.engine.MemoryConsolidationRunner
import com.mine.minechat.core.automation.trigger.TimeTriggerEngine
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.session.SessionTurnService
import org.koin.core.scope.get
import org.koin.dsl.module

// 自动化模块装配（2026-11-09 v2）：事件总线（= domain 端口实现）+ 子代理执行体（主管线一轮）+
// 编排器（时间面到期回调 + 轮次面 turn_finished 评估）+ 时间触发引擎 + 内置系统任务 Runner。
// ⚠ turns 必须 Lazy：SessionTurnService → HeadlessTurnRunner → ChatGenerationHost →（构造期）
// ToolCatalog → AgentRunTool(turns) 是真实构造环，eager 解析冷启动 StackOverflow（同 MemoryModule 纪律）。
val automationModule = module {
    single { AutomationEventBus() }
    single<com.mine.minechat.core.domain.automation.RoundAutomation> {
        com.mine.minechat.core.automation.engine.RoundAutomationEngine(
            get(), get(), get(), get(), get(), get(), get(), get(),
            lazy { getKoin().get() }, lazy { getKoin().get() }, lazy { getKoin().get() }, get(), get(), get(),
            get(), get(), get(),
        )
    }
    // domain 端口别名：feature 层（chat）/app 壳只发事件，不引 core:automation 内部件
    single<com.mine.minechat.core.domain.automation.AutomationEventPort> { get<AutomationEventBus>() }
    single { com.mine.minechat.core.automation.engine.AutomationDeliverBus() }
    single {
        AutomationChildEngine(
            sessionRepo = get(),
            forkRepo = get(),
            turns = lazy { getKoin().get<SessionTurnService>() },
        )
    }
    single {
        AutomationOrchestrator(
            taskRepo = get<AutomationRepository>(),
            childEngine = get(),
            eventBus = get(),
            deliverBus = get(),
            sessionRepo = get(),
            assistantRepo = get(),
            roundsCounter = get(),
            messageRepo = get(),
            presets = get(),
            deliveryLedger = get(), effects = get(),
            turns = lazy { getKoin().get() },
        )
    }
    single<com.mine.minechat.core.domain.automation.AutomationResultNotices> { get<com.mine.minechat.core.automation.engine.AutomationDeliverBus>() }
    // 手动触发口别名（feature:automation 消费面）
    single<com.mine.minechat.core.domain.consolidation.MemoryAutomationLauncher> { get<AutomationOrchestrator>() }
    single<AutomationDispatcher> { get<AutomationOrchestrator>() }
    // 时间触发引擎：30s tick 扫到期任务 → 委托编排器派发
    single {
        TimeTriggerEngine(
            taskRepo = get<AutomationRepository>(),
            onFire = { task -> get<AutomationOrchestrator>().runScheduled(task) },
            onDeliveryDue = { task, next, fired -> get<AutomationOrchestrator>().runScheduledDelivery(task, next, fired) },
        )
    }
    // 记忆沉淀 = 首个内置系统任务（TaskRunner 注册进编排器；MEMORY 配方执行体）
    single { MemoryConsolidationRunner(scheduler = get()) }
}
