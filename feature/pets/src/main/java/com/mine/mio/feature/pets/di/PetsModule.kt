package com.mine.mio.feature.pets.di

import android.graphics.Bitmap
import android.os.SystemClock
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.pets.engine.PetPackSession
import com.mine.mio.feature.pets.PetConfiguration
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.feature.pets.PetTasks
import com.mine.mio.feature.pets.config.PetConfigViewModel
import com.mine.mio.feature.pets.models.PetModelsViewModel
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.pack.PetPackStore
import com.mine.mio.feature.pets.runtime.PetForegroundTracker
import com.mine.mio.feature.pets.runtime.PetPositionStore
import com.mine.mio.feature.pets.runtime.PetRuntime
import kotlinx.coroutines.Dispatchers
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val petsModule = module {
    single { PetPackStore(androidContext()) }
    single { PetPackSession<Bitmap>(Dispatchers.Main.immediate) { SystemClock.uptimeMillis() } }
    single { PetForegroundTracker() }
    single { PetPositionStore(androidContext()) }
    single {
        PetTasks(get(), get(), get(), get(), get<MessageRepository>()::messageVersion, get<GreetingSeeder>()::resolveGreetings)
    }
    single {
        val messages = get<MessageRepository>()
        PetTaskTraceReader(get(), get(), messages::messageVersion) { sid, replyId ->
            messages.automationBranch(sid, replyId).dropLast(1).lastOrNull { it.role == com.mine.mio.core.model.ChatRole.User }
        }
    }
    single { PetOverlayController() }
    single { PetConfiguration(get(), get(), get(), get(), get(), get()) }
    single { PetInteraction(get(), get(), get(), get(), get(), get()) }
    single { PetRuntime(androidContext(), get(), get(), get(), get(), get(), get(), get()) }
    viewModelOf(::PetConfigViewModel)
    viewModelOf(::PetModelsViewModel)
}
