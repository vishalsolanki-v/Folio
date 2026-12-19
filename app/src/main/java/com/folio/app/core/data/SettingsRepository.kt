package com.folio.app.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.folio.app.core.designsystem.Paper
import com.folio.app.core.designsystem.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/** User preferences (plan §2.5, §4.7). */
data class Settings(
    val theme: ThemeMode = ThemeMode.System,
    val paper: Paper = Paper.Auto,
    val keepCopies: Boolean = true,
    /** Space for private copies, one of [COPIES_LIMITS_MB]. */
    val copiesLimitMb: Int = 300,
    val editorFontSp: Int = 14,
    val wordWrap: Boolean = true,
    val lineNumbers: Boolean = true,
    /** The Continue reading widget shows the page but not which file it is. */
    val hideNameInWidget: Boolean = false,
    /** The welcome guide was finished or skipped. */
    val welcomeSeen: Boolean = false,
) {
    companion object {
        val EDITOR_FONT_RANGE = 12..20
        val COPIES_LIMITS_MB = listOf(100, 300, 500, 1000, 2000)
    }
}

class SettingsRepository(private val store: DataStore<Preferences>) {
    private object Keys {
        val theme = stringPreferencesKey("theme")
        val paper = stringPreferencesKey("paper")
        val keepCopies = booleanPreferencesKey("keepCopies")
        val copiesLimitMb = intPreferencesKey("copiesLimitMb")
        val editorFontSp = intPreferencesKey("editorFontSp")
        val wordWrap = booleanPreferencesKey("wordWrap")
        val lineNumbers = booleanPreferencesKey("lineNumbers")
        val hideNameInWidget = booleanPreferencesKey("hideNameInWidget")
        val welcomeSeen = booleanPreferencesKey("welcomeSeen")
    }

    val settings: Flow<Settings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it } // corrupt file: fall back to defaults
        .map { p ->
            val defaults = Settings()
            Settings(
                theme = p[Keys.theme].toEnum(defaults.theme),
                paper = p[Keys.paper].toEnum(defaults.paper),
                keepCopies = p[Keys.keepCopies] ?: defaults.keepCopies,
                copiesLimitMb = p[Keys.copiesLimitMb]?.takeIf { it in Settings.COPIES_LIMITS_MB } ?: defaults.copiesLimitMb,
                editorFontSp = (p[Keys.editorFontSp] ?: defaults.editorFontSp).coerceIn(Settings.EDITOR_FONT_RANGE),
                wordWrap = p[Keys.wordWrap] ?: defaults.wordWrap,
                lineNumbers = p[Keys.lineNumbers] ?: defaults.lineNumbers,
                hideNameInWidget = p[Keys.hideNameInWidget] ?: defaults.hideNameInWidget,
                welcomeSeen = p[Keys.welcomeSeen] ?: defaults.welcomeSeen,
            )
        }

    suspend fun setTheme(value: ThemeMode) = store.edit { it[Keys.theme] = value.name }
    suspend fun setPaper(value: Paper) = store.edit { it[Keys.paper] = value.name }
    suspend fun setKeepCopies(value: Boolean) = store.edit { it[Keys.keepCopies] = value }
    suspend fun setCopiesLimitMb(value: Int) = store.edit { it[Keys.copiesLimitMb] = value }
    suspend fun setEditorFontSp(value: Int) = store.edit { it[Keys.editorFontSp] = value.coerceIn(Settings.EDITOR_FONT_RANGE) }
    suspend fun setWordWrap(value: Boolean) = store.edit { it[Keys.wordWrap] = value }
    suspend fun setLineNumbers(value: Boolean) = store.edit { it[Keys.lineNumbers] = value }
    suspend fun setHideNameInWidget(value: Boolean) = store.edit { it[Keys.hideNameInWidget] = value }
    /** What a Quick tools widget shows, by name; null when it was never chosen. Id 0 is for the next one added. */
    suspend fun widgetTools(id: Int): List<String>? =
        store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.first()[widgetKey(id)]?.split(',')

    /** Gives a widget that has none its own copy of [tools]. In one step, so it can't overwrite what is being chosen. */
    suspend fun keepWidgetTools(id: Int, tools: List<String>) = store.edit { if (widgetKey(id) !in it) it[widgetKey(id)] = tools.joinToString(",") }
    suspend fun setWidgetTools(id: Int, tools: List<String>) = store.edit { it[widgetKey(id)] = tools.joinToString(",") }
    suspend fun forgetWidgets(ids: IntArray) = store.edit { p -> ids.forEach { p.remove(widgetKey(it)) } }
    private fun widgetKey(id: Int) = stringPreferencesKey("widgetTools.$id")

    suspend fun setWelcomeSeen(value: Boolean) = store.edit { it[Keys.welcomeSeen] = value }
}

private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
