package com.mine.mio.feature.pets.di

import android.graphics.Bitmap
import android.os.SystemClock
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.greeting.GreetingSeeder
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
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val petsModule = module {
    single { PetPackStore(androidContext()) }
    single { PetPackSession<Bitmap>(Dispatchers.Main.immediate) { SystemClock.uptimeMillis() } }
    single { PetForegroundTracker() }
    single { PetPositionStore(androidContext()) }
    single {
        val api = get<MioApi>()
        PetTasks(
            sends = api.chat.sessionSend,
            presentation = api.agent.presentation,
            history = get(),
            queries = api.agent.queries,
            readMessage = api.chat.messages::messageVersion,
            resolveGreetings = get<GreetingSeeder>()::resolveGreetings,
        )
    }
    single {
        val api = get<MioApi>()
        val messages = api.chat.messages
        PetTaskTraceReader(
            logs = api.agent.sessionLogs,
            runs = get(),
            message = messages::messageVersion,
        ) { sid, replyId ->
            messages.automationBranch(sid, replyId).dropLast(1).lastOrNull { it.role == com.mine.mio.core.model.ChatRole.User }
        }
    }
    single { PetOverlayController() }
    single {
        val api = get<MioApi>()
        PetConfiguration(
            preferences = get(),
            assistants = api.chat.assistants,
            sessions = api.chat.sessions,
            store = get(),
            overlay = get(),
            packSession = get(),
        )
    }
    single {
        val api = get<MioApi>()
        PetInteraction(
            configuration = get(),
            sessions = api.chat.sessions,
            overlay = get(),
            tasks = get(),
            profiles = api.media.voiceProfiles,
            speech = get(),
            activeNodeId = get<com.mine.mio.core.domain.ChatSelection>().activeNodeId,
        )
    }
    single { PetRuntime(androidContext(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel {
        PetConfigViewModel(
            configuration = get(),
            preferences = get(),
            voiceProfiles = get<MioApi>().media.voiceProfiles,
        )
    }
    viewModelOf(::PetModelsViewModel)
}
