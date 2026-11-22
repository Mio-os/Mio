package com.mine.mio.feature.voice.di

import com.mine.mio.feature.voice.VoiceDetailViewModel
import com.mine.mio.feature.voice.VoiceViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val voiceModule = module {
    viewModelOf(::VoiceViewModel)
    viewModelOf(::VoiceDetailViewModel)
}
