package com.mine.minechat.feature.regex.di

import com.mine.minechat.feature.regex.RegexDetailViewModel
import com.mine.minechat.feature.regex.RegexGroupViewModel
import com.mine.minechat.feature.regex.RegexViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val regexModule = module {
    viewModelOf(::RegexViewModel)
    viewModelOf(::RegexGroupViewModel)
    viewModelOf(::RegexDetailViewModel)
}
