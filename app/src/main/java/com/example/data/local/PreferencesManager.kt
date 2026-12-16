package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pocketcode_prefs")

data class AppPreferences(
    val darkTheme: Boolean = true,
    val autoApproveTools: Boolean = false,
    val askFolderAccessPermission: Boolean = true,
    val multiKeyFailover: Boolean = true,
    val routingStrategy: RoutingStrategy = RoutingStrategy.TIER_ROUND_ROBIN,
    val webSearchEnabled: Boolean = true,
    val activeSessionId: String = "",
    val activeWorkspaceId: String = "",
    val freeModelMode: Boolean = false,
    val kiloCliInstalled: Boolean = false,
    val freeAiAutoFallback: Boolean = true,
    val kiloApiKey: String = "",
    val installedExtensions: String = ""
)

class PreferencesManager(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val AUTO_APPROVE_TOOLS = booleanPreferencesKey("auto_approve_tools")
        val ASK_FOLDER_PERMISSION = booleanPreferencesKey("ask_folder_permission")
        val MULTI_KEY_FAILOVER = booleanPreferencesKey("multi_key_failover")
        val ROUTING_STRATEGY = stringPreferencesKey("routing_strategy")
        val WEB_SEARCH_ENABLED = booleanPreferencesKey("web_search_enabled")
        val ACTIVE_SESSION_ID = stringPreferencesKey("active_session_id")
        val ACTIVE_WORKSPACE_ID = stringPreferencesKey("active_workspace_id")
        val FREE_MODEL_MODE = booleanPreferencesKey("free_model_mode")
        val KILO_CLI_INSTALLED = booleanPreferencesKey("kilo_cli_installed")
        val FREE_AI_AUTO_FALLBACK = booleanPreferencesKey("free_ai_auto_fallback")
        val KILO_API_KEY = stringPreferencesKey("kilo_api_key")
        val INSTALLED_EXTENSIONS = stringPreferencesKey("installed_extensions")
    }

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val strategy = runCatching {
            RoutingStrategy.valueOf(prefs[Keys.ROUTING_STRATEGY] ?: RoutingStrategy.TIER_ROUND_ROBIN.name)
        }.getOrDefault(RoutingStrategy.TIER_ROUND_ROBIN)

        AppPreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            autoApproveTools = prefs[Keys.AUTO_APPROVE_TOOLS] ?: false,
            askFolderAccessPermission = prefs[Keys.ASK_FOLDER_PERMISSION] ?: true,
            multiKeyFailover = prefs[Keys.MULTI_KEY_FAILOVER] ?: true,
            routingStrategy = strategy,
            webSearchEnabled = prefs[Keys.WEB_SEARCH_ENABLED] ?: true,
            activeSessionId = prefs[Keys.ACTIVE_SESSION_ID] ?: "",
            activeWorkspaceId = prefs[Keys.ACTIVE_WORKSPACE_ID] ?: "",
            freeModelMode = prefs[Keys.FREE_MODEL_MODE] ?: false,
            kiloCliInstalled = prefs[Keys.KILO_CLI_INSTALLED] ?: false,
            freeAiAutoFallback = prefs[Keys.FREE_AI_AUTO_FALLBACK] ?: true,
            kiloApiKey = prefs[Keys.KILO_API_KEY] ?: "",
            installedExtensions = prefs[Keys.INSTALLED_EXTENSIONS] ?: ""
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setAutoApproveTools(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_APPROVE_TOOLS] = enabled }
    }

    suspend fun setAskFolderAccessPermission(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ASK_FOLDER_PERMISSION] = enabled }
    }

    suspend fun setMultiKeyFailover(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MULTI_KEY_FAILOVER] = enabled }
    }

    suspend fun setRoutingStrategy(strategy: RoutingStrategy) {
        context.dataStore.edit {
            it[Keys.ROUTING_STRATEGY] = strategy.name
            it[Keys.MULTI_KEY_FAILOVER] = strategy != RoutingStrategy.SINGLE_KEY
        }
    }

    suspend fun setWebSearchEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WEB_SEARCH_ENABLED] = enabled }
    }

    suspend fun setActiveSessionId(id: String) {
        context.dataStore.edit { it[Keys.ACTIVE_SESSION_ID] = id }
    }

    suspend fun setActiveWorkspaceId(id: String) {
        context.dataStore.edit { it[Keys.ACTIVE_WORKSPACE_ID] = id }
    }

    suspend fun setFreeModelMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.FREE_MODEL_MODE] = enabled }
    }

    suspend fun setKiloCliInstalled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KILO_CLI_INSTALLED] = enabled }
    }

    suspend fun setFreeAiAutoFallback(enabled: Boolean) {
        context.dataStore.edit { it[Keys.FREE_AI_AUTO_FALLBACK] = enabled }
    }

    suspend fun setKiloApiKey(key: String) {
        context.dataStore.edit { it[Keys.KILO_API_KEY] = key.trim() }
    }

    suspend fun setInstalledExtensions(value: String) {
        context.dataStore.edit { it[Keys.INSTALLED_EXTENSIONS] = value }
    }
}
