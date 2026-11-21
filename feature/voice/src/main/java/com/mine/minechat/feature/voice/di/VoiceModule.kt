package com.mine.minechat.feature.voice.di

import com.mine.minechat.feature.voice.VoiceDetailViewModel
import com.mine.minechat.feature.voice.VoiceViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val voiceModule = module {
    viewModelOf(::VoiceViewModel)
    viewModelOf(::VoiceDetailViewModel)
}
