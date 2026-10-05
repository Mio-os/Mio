package com.mine.minechat.core.model

/**
 * 颜色模式：跟随系统 / 浅色 / 深色。
 * 个性化设置的一项，由 app 的设置页读写、data 层持久化。
 */
enum class ColorMode {
    System, Light, Dark,
}