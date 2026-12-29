package com.example.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.catch
import java.io.IOException

private val Context.dataStore by preferencesDataStore(
    name = "pypocket_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

data class EditorSettings(
    val darkTheme: Boolean = true,
    val fontSizeSp: Int = 14,
    val tabWidth: Int = 4,
    val wordWrap: Boolean = false,
    val showLineNumbers: Boolean = true,
    val autoClosePairs: Boolean = true,
    val lastOpenedFile: String = "main.py"
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val FONT_SIZE_SP = intPreferencesKey("font_size_sp")
        val TAB_WIDTH = intPreferencesKey("tab_width")
        val WORD_WRAP = booleanPreferencesKey("word_wrap")
        val SHOW_LINE_NUMBERS = booleanPreferencesKey("show_line_numbers")
        val AUTO_CLOSE_PAIRS = booleanPreferencesKey("auto_close_pairs")
        val LAST_OPENED_FILE = stringPreferencesKey("last_opened_file")
    }

    val settingsFlow: Flow<EditorSettings> = context.dataStore.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        EditorSettings(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 14).coerceIn(11, 22),
            tabWidth = if (prefs[Keys.TAB_WIDTH] == 2) 2 else 4,
            wordWrap = prefs[Keys.WORD_WRAP] ?: false,
            showLineNumbers = prefs[Keys.SHOW_LINE_NUMBERS] ?: true,
            autoClosePairs = prefs[Keys.AUTO_CLOSE_PAIRS] ?: true,
            lastOpenedFile = prefs[Keys.LAST_OPENED_FILE] ?: "main.py"
        )
    }

    suspend fun updateDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun updateFontSize(sizeSp: Int) {
        context.dataStore.edit { it[Keys.FONT_SIZE_SP] = sizeSp.coerceIn(11, 22) }
    }

    suspend fun updateTabWidth(width: Int) {
        context.dataStore.edit { it[Keys.TAB_WIDTH] = if (width == 2) 2 else 4 }
    }

    suspend fun updateWordWrap(wrap: Boolean) {
        context.dataStore.edit { it[Keys.WORD_WRAP] = wrap }
    }

    suspend fun updateShowLineNumbers(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_LINE_NUMBERS] = show }
    }

    suspend fun updateAutoClosePairs(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CLOSE_PAIRS] = enabled }
    }

    suspend fun updateLastOpenedFile(path: String) {
        context.dataStore.edit { it[Keys.LAST_OPENED_FILE] = path }
    }
}
