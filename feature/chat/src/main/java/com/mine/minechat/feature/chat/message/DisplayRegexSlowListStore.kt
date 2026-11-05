package com.mine.minechat.feature.chat.message

import android.content.Context
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer

// 慢脚本名单的 SP 持久仓：installSlowScriptStore 的装配侧实现，读一次、写异步刷盘。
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
