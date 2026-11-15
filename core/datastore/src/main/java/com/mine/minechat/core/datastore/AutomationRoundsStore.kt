package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

private val Context.automationRoundsDataStore by preferencesDataStore(name = "automation_rounds")

class AutomationRoundsStore internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.automationRoundsDataStore)

    suspend fun claim(
        taskId: String,
        sessionId: String,
        createdAt: Long,
        completedTurns: List<Long>,
        threshold: Int,
    ): Boolean {
        val key = longPreferencesKey("${taskId.length}:$taskId$sessionId")
        var claimed = false
        store.edit { prefs ->
            val cursor = prefs[key] ?: (createdAt - 1)
            val start = completedTurns.indexOfFirst { it > cursor }
            if (start >= 0) {
                val batches = (completedTurns.size - start) / threshold
                if (batches > 0) {
                    // 合并错过的完整批次，留下不足一批的轮次给下一次评估。
                    prefs[key] = completedTurns[start + batches * threshold - 1]
                    claimed = true
                }
            }
        }
        return claimed
    }

    suspend fun deleteTask(taskId: String) {
        val prefix = "${taskId.length}:$taskId"
        store.edit { prefs ->
            prefs.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { prefs.remove(it) }
        }
    }
}
