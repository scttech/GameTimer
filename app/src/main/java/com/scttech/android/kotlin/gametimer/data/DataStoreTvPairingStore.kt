package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The TV pairing: the address and certificate fingerprint in the clear, the client key encrypted by [secretBox]. */
class DataStoreTvPairingStore(
    private val dataStore: DataStore<Preferences>,
    private val secretBox: SecretBox,
) : TvPairingStore {
    override val pairedHost: Flow<String?> = dataStore.data.map { prefs ->
        prefs[HOST]?.takeIf { prefs[KEY] != null }
    }

    override suspend fun load(host: String): TvPairing? {
        val prefs = dataStore.data.first()
        if (prefs[HOST] != host) return null
        val encrypted = prefs[KEY] ?: return null
        // A key that cannot be decrypted (the keystore key was lost) counts as not paired.
        val key = runCatching { secretBox.decrypt(encrypted) }.getOrNull() ?: return null
        return TvPairing(key, prefs[CERT])
    }

    override suspend fun save(host: String, pairing: TvPairing) {
        val encrypted = secretBox.encrypt(pairing.clientKey)
        dataStore.edit {
            it[HOST] = host
            it[KEY] = encrypted
            val cert = pairing.certSha256
            if (cert != null) it[CERT] = cert else it.remove(CERT)
        }
    }

    override suspend fun clear() {
        dataStore.edit {
            it.remove(HOST)
            it.remove(KEY)
            it.remove(CERT)
        }
    }

    private companion object {
        val HOST = stringPreferencesKey("tv_paired_host")
        val KEY = stringPreferencesKey("tv_client_key_encrypted")
        val CERT = stringPreferencesKey("tv_cert_sha256")
    }
}
