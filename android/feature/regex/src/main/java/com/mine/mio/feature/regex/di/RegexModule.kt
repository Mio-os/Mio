package com.mine.mio.feature.regex.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.regex.RegexDetailViewModel
import com.mine.mio.feature.regex.RegexGroupViewModel
import com.mine.mio.feature.regex.RegexViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val regexModule = module {
    viewModel {
        val assets = get<MioApi>().assets
        RegexViewModel(assets.regexes, assets.regexGroups)
    }
    viewModel {
        val assets = get<MioApi>().assets
        RegexGroupViewModel(assets.regexGroups, assets.regexes)
    }
    viewModel { RegexDetailViewModel(get<MioApi>().assets.regexes) }
}
