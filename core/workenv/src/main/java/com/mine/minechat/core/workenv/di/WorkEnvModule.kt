package com.mine.minechat.core.workenv.di

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.workenv.WorkEnvEngine
import com.mine.minechat.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.minechat.core.workenv.WorkEnvRepositoryImpl
import com.mine.minechat.core.workenv.approval.WorkEnvApprovalGate
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * core:workenv 装配（app 的 AppModules includes 消费）：
 * Engine 单例（目录树 + 探针缓存 + 引擎选择器都在里面），三仓库接口绑定各自实现；
 * [ToolApprovalGate] 单例（M2-D10：workenv_shell 挂起等审批 + feature:chat 弹窗 collect 同一实例）。
 * AI 工具面（workenvTools）在 app 装配点用 Engine + ChatSelection + AssistantRepository + Gate 现场组，
 * 不在本 module——工具实例持运行期选择态，归 ToolCatalog 装配处管（对齐 knowledgeTools 先例）。
 */
val workenvModule = module {
    single { WorkEnvEngine(androidContext()) }
    // 引擎惰性（P1-1）：仓库构造不再拉引擎——聊天页组合创建工具 VM 时不付 engine 的 mkdirs/stat。
    single<WorkEnvRepository> { WorkEnvRepositoryImpl { get() } }
    single<WorkEnvFileRepository> { WorkEnvFileRepositoryImpl(get()) }
    single<LinuxEnvRepository> { get<WorkEnvEngine>().linuxEnv }
    single<ToolApprovalGate> { WorkEnvApprovalGate() }
}
