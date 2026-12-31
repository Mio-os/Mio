package com.mine.mio.core.datastore.di

import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.repository.ClientActivityRepositoryImpl
import com.mine.mio.core.repository.PetSettingsRepositoryImpl
import com.mine.mio.core.repository.SelectionStoreImpl
import com.mine.mio.core.repository.SettingsRepositoryImpl
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 客户端本机偏好仓储装配（仅 Android / 未来客户端宿主装配，无头 :server 绝不加载）。
fun clientPrefsModule(
    onAvatarReplaced: Scope.() -> (suspend (String) -> Unit) = { {} },
    onBackgroundRemoved: Scope.() -> (suspend (String) -> Unit) = { {} },
): Module = module {
    single<PetSettingsRepository> { PetSettingsRepositoryImpl(get()) }
    single<ClientActivityRepository> { ClientActivityRepositoryImpl(get()) }
    single { SettingsRepositoryImpl(get(), get(), onAvatarReplaced(), onBackgroundRemoved()) }
    single<SettingsRepository>(named("local_backend")) { get<SettingsRepositoryImpl>() }
    single<SettingsRepository> { get<SettingsRepositoryImpl>() }
    single { SelectionStoreImpl(get()) }
    single<SelectionStore>(named("local_backend")) { get<SelectionStoreImpl>() }
    single<SelectionStore> { get<SelectionStoreImpl>() }
}
