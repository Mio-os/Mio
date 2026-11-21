package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.tool.Tool

// appconfig 组聚合入口：一个组 = 配置管理，工具按面拆文件。
// 装配点 = app DI（仓库口 / domain 用例 / 选中态由 Koin 注入）；本模块不认识 UI。
// 面 = 助手配置 / 助手生命周期（删·复制·导卡）/ 预设 / 世界书 / 正则 / 配置层（会话快照·全局种子）。
fun appConfigTools(deps: AppConfigDeps): List<Tool> =
    assistantConfigTools(deps) +
        assistantLifecycleTools(deps) +
        presetConfigTools(deps) +
        worldBookConfigTools(deps) +
        regexConfigTools(deps) +
        sessionConfigTools(deps)