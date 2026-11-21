package com.mine.minechat.feature.pets.di

import com.mine.minechat.core.domain.greeting.GreetingSeeder
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.feature.pets.PetTasks
import com.mine.minechat.feature.pets.PetsViewModel
import com.mine.minechat.feature.pets.model.PetModelStore
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val petsModule = module {
    single { PetModelStore(androidContext()) }
    single {
        PetTasks(get(), get(), get(), get(), get<MessageRepository>()::messageVersion, get<GreetingSeeder>()::resolveGreetings)
    }
    viewModelOf(::PetsViewModel)
}
