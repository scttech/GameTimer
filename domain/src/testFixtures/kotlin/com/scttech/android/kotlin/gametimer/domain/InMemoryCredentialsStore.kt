package com.scttech.android.kotlin.gametimer.domain

import com.scttech.android.kotlin.gametimer.domain.device.kasa.KasaCredentials
import com.scttech.android.kotlin.gametimer.domain.settings.CredentialsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class InMemoryCredentialsStore(initial: KasaCredentials? = null) : CredentialsStore {
    private val state = MutableStateFlow(initial)

    override suspend fun plugCredentials(): KasaCredentials? = state.value

    override val plugUsername: Flow<String?> = state.map { it?.username }

    override suspend fun savePlugCredentials(credentials: KasaCredentials) {
        state.value = credentials
    }

    override suspend fun clearPlugCredentials() {
        state.value = null
    }
}
