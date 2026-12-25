package com.eeaao.app.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.eeaao.app.core.security.KeystoreVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.eeaaoStore by preferencesDataStore(name = "eeaao_prefs")

data class SessionState(
    val serverUrl: String = AppDefaults.DEFAULT_SERVER_URL,
    val username: String = "admin",
    val displayName: String = "",
    val role: String = "user",
    val token: String = "",
    val sessionId: String = "",
    val themeMode: String = "light",
    val isLocalMode: Boolean = false,
) {
    val isLoggedIn: Boolean get() = token.isNotBlank() || isLocalMode
    val isAdmin: Boolean get() = role.equals("admin", ignoreCase = true) && token.isNotBlank()
}

class SettingsStore(private val context: Context) {
    private val keyServer = stringPreferencesKey("server_url")
    private val keyUser = stringPreferencesKey("username")
    private val keyDisplayName = stringPreferencesKey("display_name")
    private val keyRole = stringPreferencesKey("role")
    private val keyEncJwt = stringPreferencesKey("enc_jwt")
    private val keySessionId = stringPreferencesKey("session_id")
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keyLocalMode = stringPreferencesKey("local_mode")

    val sessionFlow: Flow<SessionState> = context.eeaaoStore.data.map { p ->
        val decrypted = p[keyEncJwt]?.takeIf { it.isNotBlank() }?.let { KeystoreVault.decrypt(it) } ?: ""
        SessionState(
            serverUrl = p[keyServer] ?: AppDefaults.DEFAULT_SERVER_URL,
            username = p[keyUser] ?: "admin",
            displayName = p[keyDisplayName] ?: "",
            role = p[keyRole] ?: "user",
            token = decrypted,
            sessionId = p[keySessionId] ?: "",
            themeMode = p[keyTheme] ?: "light",
            isLocalMode = p[keyLocalMode] == "true",
        )
    }

    suspend fun current(): SessionState = sessionFlow.first()

    suspend fun saveLogin(
        serverUrl: String,
        username: String,
        token: String,
        sessionId: String,
        displayName: String = username,
        role: String = "user",
    ) {
        val enc = KeystoreVault.encrypt(token)
        context.eeaaoStore.edit { p ->
            p[keyServer] = com.eeaao.app.core.util.Formatters.normalizeServerUrl(serverUrl)
            p[keyUser] = username.trim()
            p[keyDisplayName] = displayName.trim().ifBlank { username.trim() }
            p[keyRole] = role.trim().ifBlank { "user" }
            p[keyEncJwt] = enc
            p[keySessionId] = sessionId
            p[keyLocalMode] = "false"
        }
    }

    suspend fun enterLocalMode() {
        context.eeaaoStore.edit { p ->
            p[keyLocalMode] = "true"
            p[keyDisplayName] = "Pengguna Lokal"
            p[keyUser] = "lokal"
            p[keyRole] = "local"
            p.remove(keyEncJwt)
            p.remove(keySessionId)
        }
    }

    suspend fun updateServerUrl(url: String) {
        context.eeaaoStore.edit { it[keyServer] = com.eeaao.app.core.util.Formatters.normalizeServerUrl(url) }
    }

    suspend fun updateTheme(mode: String) {
        context.eeaaoStore.edit { it[keyTheme] = mode }
    }

    suspend fun clearSession() {
        context.eeaaoStore.edit { p ->
            p.remove(keyEncJwt)
            p.remove(keySessionId)
            p[keyLocalMode] = "false"
        }
    }
}
