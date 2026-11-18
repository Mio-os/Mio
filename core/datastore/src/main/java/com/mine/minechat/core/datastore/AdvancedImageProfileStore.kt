package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first

internal val Context.advancedImageProfiles by preferencesDataStore(name = "advanced_image_profiles")

class AdvancedImageProfileStore(private val store: DataStore<Preferences>) {
    val records = store.data.map { prefs -> prefs.asMap().values.map { it as String } }

    suspend fun read(id: String): String? = store.data.first()[stringPreferencesKey(id)]

    suspend fun write(id: String, record: String?) {
        val key = stringPreferencesKey(id)
        store.edit { if (record == null) it.remove(key) else it[key] = record }
    }
}
