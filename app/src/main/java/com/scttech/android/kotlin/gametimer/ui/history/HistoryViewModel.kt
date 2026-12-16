package com.scttech.android.kotlin.gametimer.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HistoryUiState(
    val loaded: Boolean = false,
    /** Null when the profile no longer exists. */
    val childName: String? = null,
    /** Newest first. */
    val entries: List<LedgerEntry> = emptyList(),
)

@HiltViewModel
class HistoryViewModel @Inject constructor(private val manager: GameTimeManager) : ViewModel() {
    private val mutableState = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = mutableState

    fun load(childId: Long) {
        viewModelScope.launch {
            val name = manager.children().firstOrNull { it.id == childId }?.name
            val entries = if (name == null) emptyList() else manager.ledger(childId).sortedByDescending { it.at }
            mutableState.value = HistoryUiState(loaded = true, childName = name, entries = entries)
        }
    }
}
