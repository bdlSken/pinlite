package dev.pierf.pinlite.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.pierf.pinlite.domain.model.AppPreferences
import dev.pierf.pinlite.domain.model.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PreferencesManager(
    private val dataStore: DataStore<Preferences>,
) {
    val preferences: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val themeName = prefs[KEY_THEME_MODE]
        val themeMode = AppThemeMode.entries.firstOrNull { it.name == themeName } ?: AppThemeMode.SYSTEM
        val columns = (prefs[KEY_GRID_COLUMNS] ?: DEFAULT_GRID_COLUMNS).coerceIn(2, 3)
        AppPreferences(
            themeMode = themeMode,
            gridColumns = columns,
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setGridColumns(columns: Int) {
        val normalized = columns.coerceIn(2, 3)
        dataStore.edit { prefs ->
            prefs[KEY_GRID_COLUMNS] = normalized
        }
    }

    private companion object {
        const val DEFAULT_GRID_COLUMNS = 2
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_GRID_COLUMNS = intPreferencesKey("grid_columns")
    }
}
