package com.mine.minechat.feature.pets.di

import com.mine.minechat.core.domain.greeting.GreetingSeeder
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.feature.pets.PetTasks
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.model.PetModelStore
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.config.PetConfigViewModel
import com.mine.minechat.feature.pets.models.PetModelsViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val petsModule = module {
    single { PetModelStore(androidContext()) }
    single {
        PetTasks(get(), get(), get(), get(), get<MessageRepository>()::messageVersion, get<GreetingSeeder>()::resolveGreetings)
    }
    single { PetTaskTraceReader(get(), get(), get<MessageRepository>()::messageVersion) }
    single { PetConfiguration(get(), get(), get(), get(), get()) }
    single { PetInteraction(get(), get(), get(), get(), get(), get(), get()) }
    single { PetOverlayController(androidContext()) }
    viewModelOf(::PetConfigViewModel)
    viewModelOf(::PetModelsViewModel)
}
