package com.scttech.android.kotlin.gametimer.domain

import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class InMemoryTvPairingStore(initial: Pair<String, TvPairing>? = null) : TvPairingStore {
    private val state = MutableStateFlow(initial)

    override val pairedHost: Flow<String?> = state.map { it?.first }

    override suspend fun load(host: String): TvPairing? = state.value?.takeIf { it.first == host }?.second

    override suspend fun save(host: String, pairing: TvPairing) {
        state.value = host to pairing
    }

    override suspend fun clear() {
        state.value = null
    }
}
