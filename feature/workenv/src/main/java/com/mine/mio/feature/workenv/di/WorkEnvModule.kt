package com.mine.mio.feature.workenv.di

import com.mine.mio.feature.workenv.WorkEnvDetailViewModel
import com.mine.mio.feature.workenv.WorkEnvFileEditViewModel
import com.mine.mio.feature.workenv.WorkEnvViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 工作环境 feature 装配：多容器列表页 + 单容器详情页（配置/容器内部文件）+ 文件编辑页。
val workenvFeatureModule = module {
    viewModel { WorkEnvViewModel(get(), get(), getOrNull()) }
    viewModel { WorkEnvDetailViewModel(get(), get(), getOrNull()) }
    viewModelOf(::WorkEnvFileEditViewModel)
}
