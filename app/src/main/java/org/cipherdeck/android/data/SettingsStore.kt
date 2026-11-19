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
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore(name = "cipherdeck_settings")

class SettingsStore(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
    )

    private val _state = MutableStateFlow(defaults)
    val state: StateFlow<Map<String, String>> = _state.asStateFlow()

    init {
        scope.launch {
            context.dataStore.data.collect { prefs ->
                val merged = defaults.toMutableMap()
                for ((k, v) in prefs.asMap()) {
                    merged[k.name] = v.toString()
                }
                _state.value = merged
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
            context.dataStore.edit { prefs ->
                prefs[stringPreferencesKey(key)] = value
            }
        }
    }
}
