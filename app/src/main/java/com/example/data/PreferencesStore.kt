package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.editorDataStore: DataStore<Preferences> by preferencesDataStore(name = "gdscript_pad_prefs")

/**
 * Lightweight DataStore persistence for editor settings only.
 * Projects are discovered instantly by scanning the app-owned `projects/` directory.
 */
class PreferencesStore(private val context: Context) {

    private object Keys {
        val AUTO_SAVE = booleanPreferencesKey("auto_save_enabled")
        val FONT_SIZE = floatPreferencesKey("font_size_sp")
        val SHOW_LINE_NUMBERS = booleanPreferencesKey("show_line_numbers")
        val WORD_WRAP = booleanPreferencesKey("word_wrap_enabled")
        val PREVIEW_ORIENTATION = stringPreferencesKey("preview_orientation_mode")
    }

    val preferencesFlow: Flow<EditorPreferences> = context.editorDataStore.data.map { prefs ->
        EditorPreferences(
            autoSaveEnabled = prefs[Keys.AUTO_SAVE] ?: false,
            fontSizeSp = (prefs[Keys.FONT_SIZE] ?: 14f).coerceIn(10f, 24f),
            showLineNumbers = prefs[Keys.SHOW_LINE_NUMBERS] ?: true,
            wordWrap = prefs[Keys.WORD_WRAP] ?: false,
            previewOrientation = PreviewOrientationMode.fromId(prefs[Keys.PREVIEW_ORIENTATION]),
        )
    }

    suspend fun setAutoSave(enabled: Boolean) {
        context.editorDataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun setFontSize(sizeSp: Float) {
        context.editorDataStore.edit { it[Keys.FONT_SIZE] = sizeSp.coerceIn(10f, 24f) }
    }

    suspend fun setShowLineNumbers(show: Boolean) {
        context.editorDataStore.edit { it[Keys.SHOW_LINE_NUMBERS] = show }
    }

    suspend fun setWordWrap(wrap: Boolean) {
        context.editorDataStore.edit { it[Keys.WORD_WRAP] = wrap }
    }

    suspend fun setPreviewOrientation(mode: PreviewOrientationMode) {
        context.editorDataStore.edit { it[Keys.PREVIEW_ORIENTATION] = mode.id }
    }
}
