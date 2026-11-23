package com.mine.mio.core.workenv.di

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import com.mine.mio.core.workenv.tool.WorkEnvJobProvider
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// core:workenv 装配：Engine 与三仓库接口、审批闸门、Shell 后台作业提供者单例；AI 工具面与聚合中心在 app 装配点组。
val workenvModule = module {
    single { WorkEnvEngine(androidContext()) }
    // 引擎惰性：仓库构造不拉引擎，避免启动期触盘
    single<WorkEnvRepository> { WorkEnvRepositoryImpl { get() } }
    single<com.mine.mio.core.domain.workspace.WorkspaceSource> {
        com.mine.mio.core.workenv.WorkEnvWorkspaceSource(get(), get())
    }
    single<WorkEnvFileRepository> { WorkEnvFileRepositoryImpl(get()) }
    single<LinuxEnvRepository> { get<WorkEnvEngine>().linuxEnv }
    single<com.mine.mio.core.domain.tool.PermissionEnvironmentSource> {
        com.mine.mio.core.workenv.WorkEnvPermissionEnvironment(get(), get(), get())
    }
    single { WorkEnvJobProvider(get()) }
}
