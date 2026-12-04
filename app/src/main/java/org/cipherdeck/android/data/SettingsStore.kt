package org.cipherdeck.android.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.cipherdeck.android.util.TokenCrypto

private val Context.dataStore by preferencesDataStore(name = "cipherdeck_settings")

class SettingsStore(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secretKeys = setOf("sync.auth_token")

    private val defaults = mapOf(
        "appearance.style" to "system",
        "appearance.accent" to "blue",
        "appearance.text_scale" to "100",
        "security.auto_lock_seconds" to "60",
        "security.clipboard_clear_seconds" to "30",
        "security.kdf_preset" to "strong",
        "security.biometric_enabled" to "false",
        "general.device_name" to (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"),
        "vault.last_file" to "",
        "sync.server_url" to "",
        "sync.username" to "",
        "sync.auth_token" to "",
        "sync.vault_id" to "",
        "sync.mode" to "off",
        "sync.last_sync_at" to "",
        "sync.last_status" to "",
        "sync.last_sha256" to "",
        "sync.last_revision" to "",
    )

    private val _state = MutableStateFlow(defaults)
    val state: StateFlow<Map<String, String>> = _state.asStateFlow()

    init {
        scope.launch {
            context.dataStore.data.collect { prefs ->
                val merged = defaults.toMutableMap()
                for ((k, v) in prefs.asMap()) {
                    val raw = v.toString()
                    merged[k.name] = if (k.name in secretKeys) TokenCrypto.decrypt(raw) else raw
                }
                _state.value = merged
                // Migrate legacy plaintext secret values to Keystore-encrypted form
                val toMigrate = prefs.asMap().entries.filter { (k, v) ->
                    val s = v.toString()
                    k.name in secretKeys && s.isNotEmpty() && !TokenCrypto.isEncrypted(s)
                }
                if (toMigrate.isNotEmpty()) {
                    context.dataStore.edit { mutable ->
                        for ((k, v) in toMigrate) {
                            mutable[stringPreferencesKey(k.name)] = TokenCrypto.encrypt(v.toString())
                        }
                    }
                }
            }
        }
    }

    fun get(key: String): String = _state.value[key] ?: defaults[key] ?: ""

    fun int(key: String, fallback: Int): Int = get(key).toIntOrNull() ?: fallback

    fun bool(key: String): Boolean = get(key) == "true"

    fun set(key: String, value: String) {
        val next = _state.value.toMutableMap()
        next[key] = value
        _state.value = next
        scope.launch {
            val stored = if (key in secretKeys) TokenCrypto.encrypt(value) else value
            context.dataStore.edit { prefs ->
                prefs[stringPreferencesKey(key)] = stored
            }
        }
    }

    suspend fun snapshot(): Map<String, String> {
        val prefs = context.dataStore.data.first()
        val merged = defaults.toMutableMap()
        for ((k, v) in prefs.asMap()) {
            val raw = v.toString()
            merged[k.name] = if (k.name in secretKeys) TokenCrypto.decrypt(raw) else raw
        }
        _state.value = merged
        return merged
    }

    suspend fun setMany(values: Map<String, String>) {
        if (values.isEmpty()) return
        val next = _state.value.toMutableMap()
        next.putAll(values)
        _state.value = next
        context.dataStore.edit { prefs ->
            for ((k, v) in values) {
                val stored = if (k in secretKeys) TokenCrypto.encrypt(v) else v
                prefs[stringPreferencesKey(k)] = stored
            }
        }
    }
}
