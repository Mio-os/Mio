package com.mine.minechat.core.automation.di

import com.mine.minechat.core.automation.engine.AutomationEventBus
import com.mine.minechat.core.automation.engine.AutomationOrchestrator
import com.mine.minechat.core.automation.engine.AutomationRunEngine
import com.mine.minechat.core.automation.engine.MemoryConsolidationRunner
import com.mine.minechat.core.domain.repository.AutomationRepository
import org.koin.dsl.module

// 自动化模块装配：事件总线 + RunEngine + 编排器 + 内置系统任务 Runner 注册
val automationModule = module {
    single { AutomationEventBus() }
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
            sessionRepo = get(),
            assistantRepo = get(),
        )
    }
    // 记忆沉淀 = 首个内置系统任务（TaskRunner 注册进编排器）
    single { MemoryConsolidationRunner(scheduler = get()) }
}
