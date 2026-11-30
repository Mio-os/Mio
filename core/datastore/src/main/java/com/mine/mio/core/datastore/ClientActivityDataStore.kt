package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.ClientActivityStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 客户端本机启动与打开活跃统计存储（4 个标量键，仅记录设备侧 App 打开行为，不随切换远端节点清零）
class ClientActivityDataStore(
    private val store: DataStore<Preferences>,
) {
    private val keyFirstLaunchAt = longPreferencesKey("client_first_launch_at")
    private val keyLaunchCount = longPreferencesKey("client_launch_count")
    private val keyActiveDays = intPreferencesKey("client_active_days")
    private val keyLastActiveDay = stringPreferencesKey("client_last_active_day")

    val stats: Flow<ClientActivityStats> = store.data.map { prefs ->
        ClientActivityStats(
            firstLaunchAt = prefs[keyFirstLaunchAt] ?: 0L,
            launchCount = prefs[keyLaunchCount] ?: 0L,
            activeDays = prefs[keyActiveDays] ?: 0,
            lastActiveDay = prefs[keyLastActiveDay].orEmpty(),
        )
    }

    suspend fun record(now: Long, today: String, incrementLaunch: Boolean) {
        store.edit { prefs ->
            val first = prefs[keyFirstLaunchAt] ?: 0L
            if (first <= 0L || (now > 0L && now < first)) {
                prefs[keyFirstLaunchAt] = now
            }
            if (incrementLaunch) {
                prefs[keyLaunchCount] = (prefs[keyLaunchCount] ?: 0L) + 1L
            }
            val lastDay = prefs[keyLastActiveDay].orEmpty()
            if (today.isNotBlank() && today != lastDay) {
                prefs[keyActiveDays] = (prefs[keyActiveDays] ?: 0) + 1
                prefs[keyLastActiveDay] = today
            }
        }
    }
}
