package com.scttech.android.kotlin.gametimer.background

import com.scttech.android.kotlin.gametimer.domain.session.SessionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Carries the loop's latest view of the session to the service, which turns it into the notification. */
class SessionStatusRelay {
    private val mutable = MutableStateFlow<SessionStatus?>(null)
    val status: StateFlow<SessionStatus?> = mutable

    fun publish(status: SessionStatus?) {
        mutable.value = status
    }
}
