package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.scttech.android.kotlin.gametimer.domain.device.kasa.KasaCredentials
import com.scttech.android.kotlin.gametimer.domain.settings.CredentialsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The TP-Link login: the email in the clear, the password encrypted by [secretBox]. */
class DataStoreCredentialsStore(
    private val dataStore: DataStore<Preferences>,
    private val secretBox: SecretBox,
) : CredentialsStore {
    override val plugUsername: Flow<String?> = dataStore.data.map { it[USER] }

    override suspend fun plugCredentials(): KasaCredentials? {
        val prefs = dataStore.data.first()
        val user = prefs[USER] ?: return null
        val encrypted = prefs[PASSWORD] ?: return null
        // A password that cannot be decrypted (the keystore key was lost) counts as not saved.
        val password = runCatching { secretBox.decrypt(encrypted) }.getOrNull() ?: return null
        return KasaCredentials(user, password)
    }

    override suspend fun savePlugCredentials(credentials: KasaCredentials) {
        val encrypted = secretBox.encrypt(credentials.password)
        dataStore.edit {
            it[USER] = credentials.username
            it[PASSWORD] = encrypted
        }
    }

    override suspend fun clearPlugCredentials() {
        dataStore.edit {
            it.remove(USER)
            it.remove(PASSWORD)
        }
    }

    private companion object {
        val USER = stringPreferencesKey("plug_user")
        val PASSWORD = stringPreferencesKey("plug_password_encrypted")
    }
}
