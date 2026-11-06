package com.mine.minechat.core.model

// 内置全局预设 id（BootstrapService 幂等插入）：不可删除、只读，要改 = 复制一份再改；也是 presetId 为空的读时回落落点
const val BUILTIN_PRESET_ID = "builtin_default"