package com.mine.mio.feature.workenv.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.workenv.WorkEnvDetailViewModel
import com.mine.mio.feature.workenv.WorkEnvFileEditViewModel
import com.mine.mio.feature.workenv.WorkEnvViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 工作环境 feature 装配：多容器列表页 + 单容器详情页（配置/容器内部文件）+ 文件编辑页。
val workenvFeatureModule = module {
    viewModel {
        val api = get<MioApi>()
        WorkEnvViewModel(
            workEnvRepo = api.assets.workEnvs,
            fileRepo = api.assets.workEnvFiles,
            linuxEnvRepo = api.tools.linuxEnv,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        WorkEnvDetailViewModel(
            workEnvRepo = api.assets.workEnvs,
            fileRepo = api.assets.workEnvFiles,
            linuxEnvRepo = api.tools.linuxEnv,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        WorkEnvFileEditViewModel(
            fileRepo = get<MioApi>().assets.workEnvFiles,
            serverNodes = getOrNull(),
        )
    }
}
