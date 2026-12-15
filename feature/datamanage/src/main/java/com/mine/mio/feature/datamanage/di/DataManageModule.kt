package com.mine.mio.feature.datamanage.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.datamanage.DataManageViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val dataManageModule = module {
    viewModel {
        val api = get<MioApi>()
        DataManageViewModel(
            repository = api.system.dataBackup,
            isLocalNode = { !api.isRemote || api.nodeId == "local" },
        )
    }
}