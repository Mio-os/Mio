package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.tool.Tool

// appconfig 组聚合入口：一组一件（配置管理），工具清单按面拆文件。
// 装配点 = app DI（repository/selection 由 Koin 注入）；本模块不认识 UI。
fun appConfigTools(deps: AppConfigDeps): List<Tool> =
    assistantConfigTools(deps) +
        presetConfigTools(deps) +
        worldBookConfigTools(deps) +
        regexConfigTools(deps)