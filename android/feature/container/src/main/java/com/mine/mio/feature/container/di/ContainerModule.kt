package com.mine.mio.feature.container.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.container.ContainerDetailViewModel
import com.mine.mio.feature.container.ContainerFileEditViewModel
import com.mine.mio.feature.container.ContainerViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 工作环境 feature 装配：多容器列表页 + 单容器详情页（配置/容器内部文件）+ 文件编辑页。
val containerFeatureModule = module {
    viewModel {
        val api = get<MioApi>()
        ContainerViewModel(
            containerRepo = api.assets.containers,
            fileRepo = api.assets.containerFiles,
            containerRuntimeRepo = api.assets.containerRuntime,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        ContainerDetailViewModel(
            containerRepo = api.assets.containers,
            fileRepo = api.assets.containerFiles,
            containerRuntimeRepo = api.assets.containerRuntime,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        ContainerFileEditViewModel(
            fileRepo = get<MioApi>().assets.containerFiles,
            serverNodes = getOrNull(),
        )
    }
}
