package com.mine.minechat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 「提示注入」页路由（app 壳内定义）：合并 预设 / 世界书 / 正则表达式 三入口。
 * 只有 app 能认识它——三个 feature 互不依赖，聚合页必须住壳层。
 */
@Serializable
data object PromptInjectionRoute : NavKey