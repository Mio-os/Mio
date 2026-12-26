package com.mine.mio.core.designsystem.theme.style

import android.content.ComponentCallbacks2

// 设计系统可重建图形缓存内存压力统一收口门（对齐 MioApp.decideTrimMemoryAction）：
// UI_HIDDEN(20)+ 或 RUNNING_CRITICAL(15) 时清空 9-patch 阴影位图 LRU，回前景按需重烘。
object DesignSystemMemoryGate {

    @Suppress("DEPRECATION")
    fun shouldClearShadowCache(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

    fun onTrimMemory(level: Int) {
        if (shouldClearShadowCache(level)) {
            NinePatchShadowCache.clear()
        }
    }
}
