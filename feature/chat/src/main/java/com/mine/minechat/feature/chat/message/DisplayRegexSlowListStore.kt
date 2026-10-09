package com.mine.minechat.feature.chat.message

import android.content.Context
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer

/**
 * 慢脚本名单的 SP 持久仓（`display_regex_state`，SP 即权威故叫 Store——镜像/Store 命名纪律见
 * 性能技术实现.md §3.5）：[DisplayRegexTransformer.installSlowScriptStore] 的装配侧实现。
 * 读 = 装配期同步一次（小集合）；写 = 每次记名回调（罕见事件，`apply()` 异步刷盘）。
 * 崩溃窗口（apply 在飞被 kill）= 丢最后一次记名 ⇒ 该脚本下次冷启动再跑一次再记，自愈。
 */
internal class DisplayRegexSlowListStore(context: Context) : DisplayRegexTransformer.SlowScriptStore {

    private val sp = context.getSharedPreferences("display_regex_state", Context.MODE_PRIVATE)

    override fun load(): Set<String> = sp.getStringSet(KEY, null)?.toSet() ?: emptySet()

    override fun save(keys: Set<String>) {
        sp.edit().putStringSet(KEY, keys).apply()
    }

    private companion object {
        const val KEY = "slow_scripts"
    }
}
