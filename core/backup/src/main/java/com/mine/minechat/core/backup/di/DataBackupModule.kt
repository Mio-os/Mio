package com.mine.minechat.core.backup.di

import com.mine.minechat.core.backup.BackupPaths
import com.mine.minechat.core.backup.DataBackupRepositoryImpl
import com.mine.minechat.core.backup.SnapshotTaker
import com.mine.minechat.core.domain.repository.DataBackupRepository
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val dataBackupModule = module {
    single { BackupPaths.from(androidContext()) }
    single { SnapshotTaker(androidContext(), get(), get(), get(), get(), get()) }
    single<DataBackupRepository> {
        DataBackupRepositoryImpl(androidContext(), get(), get(), get(), get(), get(), get())
    }
}