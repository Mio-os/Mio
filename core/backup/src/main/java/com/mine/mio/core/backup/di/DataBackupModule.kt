package com.mine.mio.core.backup.di

import com.mine.mio.core.backup.BackupHostInfo
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.DataBackupRepositoryImpl
import com.mine.mio.core.backup.SnapshotTaker
import com.mine.mio.core.domain.repository.DataBackupRepository
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 纯 JVM 整机备份装配：Android 由 app/di/DataBackupAndroidModule 包装，无头服务端由 :server 直接传入目录。
fun dataBackupCoreModule(
    paths: Scope.() -> BackupPaths,
    hostInfo: Scope.() -> BackupHostInfo = { BackupHostInfo() },
): Module = module {
    single { paths() }
    single { hostInfo() }
    single { SnapshotTaker(get(), get(), get(), get(), get(), get(), get()) }
    single { DataBackupRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single<DataBackupRepository>(named("local_backend")) { get<DataBackupRepositoryImpl>() }
    single<DataBackupRepository> { get<DataBackupRepositoryImpl>() }
}
