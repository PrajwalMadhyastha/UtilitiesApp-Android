package com.prajwal.utilities.tools.devices.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.prajwal.utilities.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// Lives in files/datastore/, which the backup rules (sharedpref only) leave out, so the token
// never ends up in a device backup.
val Context.devicesDataStore: DataStore<Preferences> by preferencesDataStore(name = "devices_settings")

/** Where the device-bridge is and how to authenticate with it. */
data class BridgeConfig(
    val baseUrl: String,
    val token: String
) {
    val hasToken: Boolean get() = token.isNotBlank()
}

/**
 * Bridge URL + token, stored the same way the Challan tracker stores its RapidAPI key:
 * DataStore first, falling back to optional `devicebridge.url` / `devicebridge.token`
 * entries in local.properties (injected into BuildConfig, never committed).
 */
class DevicesPreferences(private val context: Context) {

    companion object {
        private val KEY_BASE_URL = stringPreferencesKey("bridge_base_url")
        private val KEY_TOKEN = stringPreferencesKey("bridge_token")

        const val DEFAULT_BASE_URL = "http://192.168.1.15:8086"
    }

    val config: Flow<BridgeConfig> = context.devicesDataStore.data.map { prefs ->
        BridgeConfig(
            baseUrl = prefs[KEY_BASE_URL]?.takeIf { it.isNotBlank() }
                ?: BuildConfig.DEVICE_BRIDGE_URL.ifBlank { DEFAULT_BASE_URL },
            token = prefs[KEY_TOKEN]?.takeIf { it.isNotBlank() } ?: BuildConfig.DEVICE_BRIDGE_TOKEN
        )
    }

    suspend fun save(baseUrl: String, token: String) {
        context.devicesDataStore.edit { prefs ->
            prefs[KEY_BASE_URL] = baseUrl.trim().trimEnd('/')
            prefs[KEY_TOKEN] = token.trim().removePrefix("Bearer ").trim()
        }
    }
}
