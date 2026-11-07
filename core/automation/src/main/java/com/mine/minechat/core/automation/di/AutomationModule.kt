package com.mine.minechat.core.automation.di

import com.mine.minechat.core.automation.engine.AutomationEventBus
import com.mine.minechat.core.automation.engine.AutomationOrchestrator
import com.mine.minechat.core.automation.engine.AutomationRunEngine
import com.mine.minechat.core.automation.engine.MemoryConsolidationRunner
import com.mine.minechat.core.automation.trigger.TimeTriggerEngine
import com.mine.minechat.core.domain.repository.AutomationRepository
import org.koin.dsl.module

// 自动化模块装配：事件总线 + RunEngine + 编排器 + 时间触发引擎 + 内置系统任务 Runner
val automationModule = module {
    single { AutomationEventBus() }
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
