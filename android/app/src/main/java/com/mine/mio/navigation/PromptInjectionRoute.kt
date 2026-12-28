package com.mine.mio.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 「提示注入」页路由：合并预设/显示正则双入口，聚合页必须住 app 壳
@Serializable
data object PromptInjectionRoute : NavKey