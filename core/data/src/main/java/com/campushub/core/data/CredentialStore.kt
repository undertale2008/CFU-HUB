package com.campushub.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.campushub.core.data.crypto.KeystoreCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

interface CredentialStore {
    suspend fun put(serviceId: String, key: String, value: String)
    suspend fun get(serviceId: String, key: String): String?
    suspend fun remove(serviceId: String, key: String)
    suspend fun clear(serviceId: String)
}

private val Context.credentialsDataStore by preferencesDataStore(name = "credentials")

/**
 * 账号、cookie、token 等敏感信息统一走这里：
 * 写入前用 Android Keystore 的 AES-256-GCM 加密，磁盘上只有密文。
 */
class EncryptedCredentialStore(
    private val context: Context,
    private val cipher: KeystoreCipher = KeystoreCipher(),
) : CredentialStore {

    override suspend fun put(serviceId: String, key: String, value: String) {
        withContext(Dispatchers.IO) {
            context.credentialsDataStore.edit { prefs ->
                prefs[stringPreferencesKey(prefKey(serviceId, key))] = cipher.encrypt(value)
            }
        }
    }

    override suspend fun get(serviceId: String, key: String): String? = withContext(Dispatchers.IO) {
        val raw = context.credentialsDataStore.data.first()[stringPreferencesKey(prefKey(serviceId, key))]
            ?: return@withContext null
        cipher.decrypt(raw)
    }

    override suspend fun remove(serviceId: String, key: String) {
        withContext(Dispatchers.IO) {
            context.credentialsDataStore.edit { prefs ->
                prefs.remove(stringPreferencesKey(prefKey(serviceId, key)))
            }
        }
    }

    override suspend fun clear(serviceId: String) {
        val prefix = "$serviceId."
        withContext(Dispatchers.IO) {
            context.credentialsDataStore.edit { prefs ->
                prefs.asMap().keys
                    .filter { it.name.startsWith(prefix) }
                    .forEach { prefs.remove(it) }
            }
        }
    }

    private fun prefKey(serviceId: String, key: String) = "$serviceId.$key"
}
