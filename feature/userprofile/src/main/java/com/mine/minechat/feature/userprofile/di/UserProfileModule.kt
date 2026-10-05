package com.mine.minechat.feature.userprofile.di

import com.mine.minechat.feature.userprofile.UserProfileViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val userProfileModule = module {
    viewModelOf(::UserProfileViewModel)
}
