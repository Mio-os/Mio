package com.mine.mio.feature.regex.di

import com.mine.mio.feature.regex.RegexDetailViewModel
import com.mine.mio.feature.regex.RegexGroupViewModel
import com.mine.mio.feature.regex.RegexViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val regexModule = module {
    viewModelOf(::RegexViewModel)
    viewModelOf(::RegexGroupViewModel)
    viewModelOf(::RegexDetailViewModel)
}
