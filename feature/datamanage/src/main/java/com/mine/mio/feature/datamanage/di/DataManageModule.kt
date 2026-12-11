package com.mine.mio.feature.datamanage.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.datamanage.DataManageViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val dataManageModule = module {
    viewModel { DataManageViewModel(repository = get<MioApi>().system.dataBackup) }
}