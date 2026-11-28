package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class AdvancedImageProfileStore(private val store: DataStore<Preferences>) {
    val records = store.data.map { prefs -> prefs.asMap().values.map { it as String } }

    suspend fun read(id: String): String? = store.data.first()[stringPreferencesKey(id)]

    suspend fun write(id: String, record: String?) {
        val key = stringPreferencesKey(id)
        store.edit { if (record == null) it.remove(key) else it[key] = record }
    }
}
