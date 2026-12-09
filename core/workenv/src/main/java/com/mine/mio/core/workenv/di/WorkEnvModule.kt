package com.mine.mio.core.workenv.di

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.workspace.WorkspaceSource
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvPermissionEnvironment
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvWorkspaceSource
import com.mine.mio.core.workenv.WorkspaceRepositoryImpl
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import com.mine.mio.core.workenv.tool.WorkEnvJobProvider
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File

// 平台无关公共装配（纯 JVM）：由各平台壳（workenvAndroidModule / hostWorkEnvModule）提供 WorkEnvEngine 单例。
// 每次取用创建新 Module 实例，避免多 KoinApplication（同进程双节点 / 单测）共享 SingleInstanceFactory 缓存。
val workenvCoreModule: Module
    get() = module {
    // 引擎惰性：仓库构造不拉引擎，避免启动期触盘
    single { WorkEnvRepositoryImpl { get() } }
    single<WorkEnvRepository>(named("local_backend")) { get<WorkEnvRepositoryImpl>() }
    single<WorkEnvRepository> { get<WorkEnvRepositoryImpl>() }
    single { WorkspaceRepositoryImpl { get() } }
    single<WorkspaceRepository>(named("local_backend")) { get<WorkspaceRepositoryImpl>() }
    single<WorkspaceRepository> { get<WorkspaceRepositoryImpl>() }
    single<WorkspaceSource> { WorkEnvWorkspaceSource(get(), getOrNull(named("local_backend")) ?: get()) }
    single { WorkEnvFileRepositoryImpl(get()) }
    single<WorkEnvFileRepository>(named("local_backend")) { get<WorkEnvFileRepositoryImpl>() }
    single<WorkEnvFileRepository> { get<WorkEnvFileRepositoryImpl>() }
    single<LinuxEnvRepository>(named("local_backend")) { get<WorkEnvEngine>().linuxEnv }
    single<LinuxEnvRepository> { get<LinuxEnvRepository>(named("local_backend")) }
    single<PermissionEnvironmentSource>(named("local_backend")) {
        WorkEnvPermissionEnvironment(
            get(),
            getOrNull(named("local_backend")) ?: get(),
            getOrNull(named("local_backend")) ?: get(),
        )
    }
    single<PermissionEnvironmentSource> { get<PermissionEnvironmentSource>(named("local_backend")) }
    single { WorkEnvJobProvider(get()) }
}

// 桌面 / 服务器纯 JVM 装配（Windows / Linux 直接调用，零 Android 依赖）
fun hostWorkEnvModule(
    baseDir: File,
    skillsDir: File? = null,
    bundledBinDir: File? = null,
    defaultDirectAccess: Boolean = false,
    platform: HostPlatform = HostPlatform.detectJvm(),
    defaultWorkingDir: File? = null,
): Module = module {
    single {
        HostWorkEnvFactory.create(
            baseDir = baseDir,
            skillsDir = skillsDir,
            bundledBinDir = bundledBinDir,
            defaultDirectAccess = defaultDirectAccess,
            platform = platform,
            defaultWorkingDir = defaultWorkingDir,
        )
    }
    includes(workenvCoreModule)
}
