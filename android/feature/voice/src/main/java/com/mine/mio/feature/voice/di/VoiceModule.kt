package com.mine.mio.feature.voice.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.voice.VoiceDetailViewModel
import com.mine.mio.feature.voice.VoiceViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val voiceModule = module {
    viewModel { VoiceViewModel(repo = get<MioApi>().media.voiceProfiles) }
    viewModel { VoiceDetailViewModel(repo = get<MioApi>().media.voiceProfiles) }
}
