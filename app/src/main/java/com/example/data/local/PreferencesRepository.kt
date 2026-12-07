package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.SafTreeBookmark
import com.example.data.model.SortField
import com.example.data.model.ThemeMode
import com.example.data.model.ViewMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "priyansh_file_manager_prefs")

data class AppPreferences(
    val viewMode: ViewMode = ViewMode.LIST,
    val sortField: SortField = SortField.NAME,
    val sortAscending: Boolean = true,
    val showHiddenFiles: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val starredPaths: Set<String> = emptySet(),
    val recentPaths: List<String> = emptyList(),
    val vaultPinHash: String = "",
    val vaultPinSalt: String = "",
    val safBookmarks: List<SafTreeBookmark> = emptyList()
) {
    val hasVaultPin: Boolean
        get() = vaultPinHash.isNotBlank() && vaultPinSalt.isNotBlank()
}

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val VIEW_MODE = stringPreferencesKey("view_mode")
        val SORT_FIELD = stringPreferencesKey("sort_field")
        val SORT_ASC = booleanPreferencesKey("sort_asc")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val STARRED_PATHS = stringSetPreferencesKey("starred_paths")
        val RECENT_PATHS = stringPreferencesKey("recent_paths")
        val VAULT_PIN_HASH = stringPreferencesKey("vault_pin_hash")
        val VAULT_PIN_SALT = stringPreferencesKey("vault_pin_salt")
        val SAF_BOOKMARKS = stringSetPreferencesKey("saf_bookmarks")
    }

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val viewMode = ViewMode.entries.firstOrNull { it.name == prefs[Keys.VIEW_MODE] } ?: ViewMode.LIST
        val sortField = SortField.entries.firstOrNull { it.name == prefs[Keys.SORT_FIELD] } ?: SortField.NAME
        val themeMode = ThemeMode.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] } ?: ThemeMode.SYSTEM
        val recents = (prefs[Keys.RECENT_PATHS] ?: "")
            .split("\n")
            .filter { it.isNotBlank() }
        val bookmarks = (prefs[Keys.SAF_BOOKMARKS] ?: emptySet())
            .mapNotNull { entry ->
                val idx = entry.indexOf('|')
                if (idx <= 0) null
                else SafTreeBookmark(
                    uriString = entry.substring(0, idx),
                    displayName = entry.substring(idx + 1)
                )
            }
            .sortedBy { it.displayName.lowercase() }

        AppPreferences(
            viewMode = viewMode,
            sortField = sortField,
            sortAscending = prefs[Keys.SORT_ASC] ?: true,
            showHiddenFiles = prefs[Keys.SHOW_HIDDEN] ?: false,
            themeMode = themeMode,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            starredPaths = prefs[Keys.STARRED_PATHS] ?: emptySet(),
            recentPaths = recents,
            vaultPinHash = prefs[Keys.VAULT_PIN_HASH] ?: "",
            vaultPinSalt = prefs[Keys.VAULT_PIN_SALT] ?: "",
            safBookmarks = bookmarks
        )
    }

    suspend fun setViewMode(mode: ViewMode) {
        context.dataStore.edit { it[Keys.VIEW_MODE] = mode.name }
    }

    suspend fun setSort(field: SortField, ascending: Boolean) {
        context.dataStore.edit {
            it[Keys.SORT_FIELD] = field.name
            it[Keys.SORT_ASC] = ascending
        }
    }

    suspend fun setShowHidden(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_HIDDEN] = show }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun toggleStarred(relativePath: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.STARRED_PATHS]?.toMutableSet() ?: mutableSetOf()
            if (!current.add(relativePath)) current.remove(relativePath)
            prefs[Keys.STARRED_PATHS] = current
        }
    }

    suspend fun recordRecent(absolutePath: String) {
        context.dataStore.edit { prefs ->
            val existing = (prefs[Keys.RECENT_PATHS] ?: "")
                .split("\n")
                .filter { it.isNotBlank() && it != absolutePath }
            val updated = (listOf(absolutePath) + existing).take(15)
            prefs[Keys.RECENT_PATHS] = updated.joinToString("\n")
        }
    }

    suspend fun setVaultPin(hashHex: String, saltHex: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.VAULT_PIN_HASH] = hashHex
            prefs[Keys.VAULT_PIN_SALT] = saltHex
        }
    }

    suspend fun clearVaultPin() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.VAULT_PIN_HASH)
            prefs.remove(Keys.VAULT_PIN_SALT)
        }
    }

    suspend fun addSafBookmark(uriString: String, displayName: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SAF_BOOKMARKS]?.toMutableSet() ?: mutableSetOf()
            current.removeAll { it.startsWith("$uriString|") }
            current.add("$uriString|$displayName")
            prefs[Keys.SAF_BOOKMARKS] = current
        }
    }

    suspend fun removeSafBookmark(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SAF_BOOKMARKS]?.toMutableSet() ?: mutableSetOf()
            current.removeAll { it.startsWith("$uriString|") }
            prefs[Keys.SAF_BOOKMARKS] = current
        }
    }
}
