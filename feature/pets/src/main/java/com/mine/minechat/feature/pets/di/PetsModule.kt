package com.mine.minechat.feature.pets.di

import com.mine.minechat.core.domain.greeting.GreetingSeeder
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.PetTasks
import com.mine.minechat.feature.pets.config.PetConfigViewModel
import com.mine.minechat.feature.pets.model.PetGlSession
import com.mine.minechat.feature.pets.model.PetModelStore
import com.mine.minechat.feature.pets.models.PetModelsViewModel
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.runtime.PetForegroundTracker
import com.mine.minechat.feature.pets.runtime.PetPositionStore
import com.mine.minechat.feature.pets.runtime.PetRuntime
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val petsModule = module {
    single { PetModelStore(androidContext()) }
    single { PetGlSession() }
    single { PetForegroundTracker() }
    single { PetPositionStore(androidContext()) }
    single {
        PetTasks(get(), get(), get(), get(), get<MessageRepository>()::messageVersion, get<GreetingSeeder>()::resolveGreetings)
    }
    single { PetTaskTraceReader(get(), get(), get<MessageRepository>()::messageVersion) }
    single { PetOverlayController() }
    single { PetConfiguration(get(), get(), get(), get(), get(), get()) }
    single { PetInteraction(get(), get(), get(), get(), get(), get()) }
    single { PetRuntime(androidContext(), get(), get(), get(), get(), get(), get(), get()) }
    viewModelOf(::PetConfigViewModel)
    viewModelOf(::PetModelsViewModel)
}
