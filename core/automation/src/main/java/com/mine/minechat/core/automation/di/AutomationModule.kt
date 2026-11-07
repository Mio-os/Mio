package com.mine.minechat.core.automation.di

import com.mine.minechat.core.automation.engine.AutomationEventBus
import com.mine.minechat.core.automation.engine.AutomationOrchestrator
import com.mine.minechat.core.automation.engine.AutomationRunEngine
import com.mine.minechat.core.domain.repository.AutomationRepository
import org.koin.dsl.module

// 自动化模块装配（Koin single：事件总线 + RunEngine + 编排器；仓库实现在 core:repository 装配）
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
}
