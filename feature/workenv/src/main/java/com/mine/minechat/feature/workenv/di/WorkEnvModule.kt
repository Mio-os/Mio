package com.mine.minechat.feature.workenv.di

import com.mine.minechat.feature.workenv.WorkEnvDetailViewModel
import com.mine.minechat.feature.workenv.WorkEnvFileEditViewModel
import com.mine.minechat.feature.workenv.WorkEnvViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 工作环境 feature 装配：列表页 + 详情页（含配置/文件两页签）+ 文件编辑页（高级文本编辑器）。
val workenvFeatureModule = module {
    viewModelOf(::WorkEnvViewModel)
    viewModelOf(::WorkEnvDetailViewModel)
    viewModelOf(::WorkEnvFileEditViewModel)
}
