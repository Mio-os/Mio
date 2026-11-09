package com.mine.minechat.core.automation.di

import com.mine.minechat.core.automation.engine.AutomationEventBus
import com.mine.minechat.core.automation.engine.AutomationOrchestrator
import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.automation.engine.AutomationRunEngine
import com.mine.minechat.core.automation.engine.MemoryConsolidationRunner
import com.mine.minechat.core.automation.trigger.TimeTriggerEngine
import com.mine.minechat.core.domain.repository.AutomationRepository
import org.koin.dsl.module

// 自动化模块装配（2026-11-09 通用任务系统重构）：事件总线（= domain 端口实现）+ RunEngine +
// 编排器（init 订阅总线）+ 时间触发引擎 + 内置系统任务 Runner
val automationModule = module {
    single { AutomationEventBus() }
    // domain 端口别名：feature 层（chat）/app 壳只发事件，不引 core:automation 内部件
    single<com.mine.minechat.core.domain.automation.AutomationEventPort> { get<AutomationEventBus>() }
    single { com.mine.minechat.core.automation.engine.AutomationDeliverBus() }
    single {
        AutomationRunEngine(
            streamRepo = get(),
            sessionRepo = get(),
            messageRepo = get(),
        )
    }
    single {
        AutomationOrchestrator(
            taskRepo = get<AutomationRepository>(),
            runEngine = get(),
            eventBus = get(),
            deliverBus = get(),
            sessionRepo = get(),
            assistantRepo = get(),
        )
    }
    // 手动触发口别名（feature:automation 消费面）
    single<AutomationDispatcher> { get<AutomationOrchestrator>() }
    // 时间触发引擎：30s tick 扫到期任务 → 委托编排器派发
    single {
        TimeTriggerEngine(
            taskRepo = get<AutomationRepository>(),
            onFire = { task -> get<AutomationOrchestrator>().runNow(task.id) },
        )
    }
    // 记忆沉淀 = 首个内置系统任务（TaskRunner 注册进编排器）
    single { MemoryConsolidationRunner(scheduler = get()) }
}
