package com.mine.mio.feature.chat.pipeline

import android.content.Context
import android.content.SharedPreferences
import com.mine.mio.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.NodeStorageLayout
import java.util.concurrent.ConcurrentHashMap

// 慢脚本名单的节点隔离 SP 持久仓：本机节点沿用 `display_regex_state`，远端节点按 `nodeId` 分桶。
internal class DisplayRegexSlowListStore(
    private val context: Context,
    private val currentNodeIdProvider: () -> String = { LOCAL_SERVER_NODE_ID },
) : DisplayRegexTransformer.SlowScriptStore {

    private val prefsCache = ConcurrentHashMap<String, SharedPreferences>()

    private fun prefsFor(nodeId: String = currentNodeIdProvider()): SharedPreferences {
        val name = NodeStorageLayout.nodePrefsName(FILE_NAME, nodeId)
        return prefsCache.computeIfAbsent(name) { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
    }

    override fun load(): Set<String> = prefsFor().getStringSet(KEY, null)?.toSet() ?: emptySet()

    override fun save(keys: Set<String>) {
        prefsFor().edit().putStringSet(KEY, keys).apply()
    }

    fun deleteNodeState(nodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(nodeId)
        if (normalized == LOCAL_SERVER_NODE_ID) return
        val name = NodeStorageLayout.nodePrefsName(FILE_NAME, normalized)
        prefsCache.remove(name)?.edit()?.clear()?.apply()
        runCatching { context.deleteSharedPreferences(name) }
    }

    private companion object {
        const val FILE_NAME = "display_regex_state"
        const val KEY = "slow_scripts"
    }
}
