package com.mine.minechat.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings
import kotlinx.serialization.json.Json

internal val themeIdKey = stringPreferencesKey("theme_id")
internal val customThemesKey = stringPreferencesKey("custom_themes")

internal class CustomThemeStore(private val preferences: DataStore<Preferences>) {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(settings: Preferences): List<CustomTheme> =
        settings[customThemesKey]?.let { json.decodeFromString<List<CustomTheme>>(it) }.orEmpty()

    suspend fun create(theme: CustomTheme) {
        preferences.edit { settings ->
            val themes = read(settings)
            check(themes.none { it.id == theme.id }) { "Custom theme already exists: ${theme.id}" }
            settings[customThemesKey] = json.encodeToString(themes + theme)
            settings[themeIdKey] = theme.id
        }
    }

    suspend fun update(theme: CustomTheme): Boolean {
        var found = false
        preferences.edit { settings ->
            val themes = read(settings).toMutableList()
            val index = themes.indexOfFirst { it.id == theme.id }
            if (index < 0) return@edit
            themes[index] = theme
            settings[customThemesKey] = json.encodeToString(themes)
            settings[themeIdKey] = theme.id
            found = true
        }
        return found
    }

    suspend fun delete(id: String) {
        preferences.edit { settings ->
            val themes = read(settings)
            settings[customThemesKey] = json.encodeToString(themes.filterNot { it.id == id })
            if (settings[themeIdKey] == id) settings[themeIdKey] = ThemeSettings.DEFAULT_THEME_ID
        }
    }
}
