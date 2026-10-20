package com.mine.minechat.feature.workenv.di

import com.mine.minechat.feature.workenv.ContainerDetailViewModel
import com.mine.minechat.feature.workenv.LinuxEnvViewModel
import com.mine.minechat.feature.workenv.WorkEnvDetailViewModel
import com.mine.minechat.feature.workenv.WorkEnvViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 工作环境 feature 装配：列表页 + 详情页 + 容器列表页 + 容器信息页（M3）ViewModel（app 壳 includes 汇聚）
val workenvFeatureModule = module {
    viewModelOf(::WorkEnvViewModel)
    viewModelOf(::WorkEnvDetailViewModel)
    viewModelOf(::LinuxEnvViewModel)
    viewModelOf(::ContainerDetailViewModel)
}
