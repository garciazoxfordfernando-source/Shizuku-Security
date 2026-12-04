package com.example.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "shizuku_security_prefs")

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class AppPreferences(
    val autoRestrictOnExitEnabled: Boolean = false,
    val autoRestrictDelaySeconds: Int = 15,
    val autoFreezeEnabled: Boolean = false,
    val temporaryBypassDurationSeconds: Int = 60,
    val rememberRulesOnReinstall: Boolean = false,
    val floatingMenuEnabled: Boolean = false,
    val floatingMenuX: Int = 24,
    val floatingMenuY: Int = 240,
    val floatingMenuRestoreDelaySeconds: Int = 10,
    val dozeOnScreenOffEnabled: Boolean = false,
    val dozeScreenOffDelaySeconds: Int = 30,
    val dozeUnforceOnUnlock: Boolean = true,
    val dozeProtectedPackages: Set<String> = emptySet(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = true
)

class AppPreferencesStore(private val context: Context) {

    private object Keys {
        val AUTO_RESTRICT_ENABLED = booleanPreferencesKey("auto_restrict_enabled")
        val AUTO_RESTRICT_DELAY = intPreferencesKey("auto_restrict_delay_seconds")
        val AUTO_FREEZE_ENABLED = booleanPreferencesKey("auto_freeze_enabled")
        val TEMPORARY_BYPASS_DURATION = intPreferencesKey("temporary_bypass_duration_seconds")
        val REMEMBER_REINSTALL = booleanPreferencesKey("remember_rules_on_reinstall")
        val FLOATING_MENU_ENABLED = booleanPreferencesKey("floating_menu_enabled")
        val FLOATING_MENU_X = intPreferencesKey("floating_menu_x")
        val FLOATING_MENU_Y = intPreferencesKey("floating_menu_y")
        val FLOATING_MENU_DELAY = intPreferencesKey("floating_menu_delay_seconds")
        val DOZE_SCREEN_OFF_ENABLED = booleanPreferencesKey("doze_screen_off_enabled")
        val DOZE_SCREEN_OFF_DELAY = intPreferencesKey("doze_screen_off_delay_seconds")
        val DOZE_UNFORCE_ON_UNLOCK = booleanPreferencesKey("doze_unforce_on_unlock")
        val DOZE_PROTECTED_PKGS = stringSetPreferencesKey("doze_protected_packages")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color_enabled")
    }

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        AppPreferences(
            autoRestrictOnExitEnabled = prefs[Keys.AUTO_RESTRICT_ENABLED] ?: false,
            autoRestrictDelaySeconds = (prefs[Keys.AUTO_RESTRICT_DELAY] ?: 15).coerceIn(5, 300),
            autoFreezeEnabled = prefs[Keys.AUTO_FREEZE_ENABLED] ?: false,
            temporaryBypassDurationSeconds = (prefs[Keys.TEMPORARY_BYPASS_DURATION] ?: 60).coerceIn(10, 600),
            rememberRulesOnReinstall = prefs[Keys.REMEMBER_REINSTALL] ?: false,
            floatingMenuEnabled = prefs[Keys.FLOATING_MENU_ENABLED] ?: false,
            floatingMenuX = prefs[Keys.FLOATING_MENU_X] ?: 24,
            floatingMenuY = prefs[Keys.FLOATING_MENU_Y] ?: 240,
            floatingMenuRestoreDelaySeconds = (prefs[Keys.FLOATING_MENU_DELAY] ?: 10).coerceIn(3, 120),
            dozeOnScreenOffEnabled = prefs[Keys.DOZE_SCREEN_OFF_ENABLED] ?: false,
            dozeScreenOffDelaySeconds = (prefs[Keys.DOZE_SCREEN_OFF_DELAY] ?: 30).coerceIn(5, 600),
            dozeUnforceOnUnlock = prefs[Keys.DOZE_UNFORCE_ON_UNLOCK] ?: true,
            dozeProtectedPackages = prefs[Keys.DOZE_PROTECTED_PKGS] ?: emptySet(),
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR] ?: true
        )
    }

    suspend fun setAutoRestrictEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RESTRICT_ENABLED] = enabled }
    }

    suspend fun setAutoRestrictDelaySeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.AUTO_RESTRICT_DELAY] = seconds.coerceIn(5, 300) }
    }

    suspend fun setAutoFreezeEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_FREEZE_ENABLED] = enabled }
    }

    suspend fun setTemporaryBypassDurationSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.TEMPORARY_BYPASS_DURATION] = seconds.coerceIn(10, 600) }
    }

    suspend fun setRememberRulesOnReinstall(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMEMBER_REINSTALL] = enabled }
    }

    suspend fun setFloatingMenuEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.FLOATING_MENU_ENABLED] = enabled }
    }

    suspend fun setFloatingMenuPosition(x: Int, y: Int) {
        context.dataStore.edit {
            it[Keys.FLOATING_MENU_X] = x
            it[Keys.FLOATING_MENU_Y] = y
        }
    }

    suspend fun setFloatingMenuRestoreDelaySeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.FLOATING_MENU_DELAY] = seconds.coerceIn(3, 120) }
    }

    suspend fun setDozeOnScreenOffEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DOZE_SCREEN_OFF_ENABLED] = enabled }
    }

    suspend fun setDozeScreenOffDelaySeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.DOZE_SCREEN_OFF_DELAY] = seconds.coerceIn(5, 600) }
    }

    suspend fun setDozeUnforceOnUnlock(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DOZE_UNFORCE_ON_UNLOCK] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }
}
