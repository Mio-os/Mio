package com.mine.minechat.core.workenv.di

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.tool.BackgroundJobCenter
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.workenv.WorkEnvEngine
import com.mine.minechat.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.minechat.core.workenv.WorkEnvRepositoryImpl
import com.mine.minechat.core.workenv.approval.WorkEnvApprovalGate
import com.mine.minechat.core.workenv.tool.BackgroundJobCenterImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// core:workenv 装配：Engine 与三仓库接口、审批闸门、后台作业可见面单例；AI 工具面在 app 装配点现场组（不在本 module）。
val workenvModule = module {
    single { WorkEnvEngine(androidContext()) }
    // 引擎惰性：仓库构造不拉引擎，避免启动期触盘
    single<WorkEnvRepository> { WorkEnvRepositoryImpl { get() } }
    single<WorkEnvFileRepository> { WorkEnvFileRepositoryImpl(get()) }
    single<LinuxEnvRepository> { get<WorkEnvEngine>().linuxEnv }
    single<ToolApprovalGate> { WorkEnvApprovalGate() }
    single<BackgroundJobCenter> { BackgroundJobCenterImpl(get()) }
}
