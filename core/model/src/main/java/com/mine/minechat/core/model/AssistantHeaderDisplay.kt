package com.mine.minechat.core.model

/**
 * 「助手头像显示」二选一（对应设置·展示组第三项）：
 *  - [Assistant]：助手消息头部显示助手头像 + 助手名称（默认）；
 *  - [Model]：助手消息头部显示当前模型的品牌 logo + 模型名称。
 * 助手消息头部始终显示（无「关闭」态）；用户消息头部是否显示由「显示用户头像」布尔开关独立控制。
 */
enum class AssistantHeaderDisplay { Assistant, Model }