package com.scttech.android.kotlin.gametimer.domain.device

import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether the TV could be controlled when last asked. */
sealed interface TvStatus {
    /** Something is in progress and the answer is not in yet. */
    val isBusy: Boolean get() = false

    data object Unchecked : TvStatus

    data object Checking : TvStatus {
        override val isBusy = true
    }

    /** Connecting in order to pair. */
    data object Pairing : TvStatus {
        override val isBusy = true
    }

    /** The prompt is on the TV screen, waiting for the remote. */
    data object AwaitingApproval : TvStatus {
        override val isBusy = true
    }

    data object Ready : TvStatus

    data class Problem(val reason: DeviceFailure, val afterPairing: Boolean = false) : TvStatus {
        /** A changed certificate or a missing address has to be dealt with in Settings first. */
        val canPair: Boolean
            get() = reason == DeviceFailure.NotPaired ||
                (afterPairing && reason != DeviceFailure.CertificateChanged && reason != DeviceFailure.NotConfigured)
    }
}

/**
 * Asks the TV whether it can be controlled. A TV that no longer knows the app is paired again straight away. If
 * that fails, the prompt is not put up again by itself until the TV has worked once more, so an ignored prompt does
 * not come back every time the app is opened. A TV that moved to a new address is looked for and followed.
 */
class TvHealth(private val tv: TvClient, private val setup: TvSetup, private val locator: TvLocator) {
    private val mutableStatus = MutableStateFlow<TvStatus>(TvStatus.Unchecked)
    val status: StateFlow<TvStatus> = mutableStatus

    private val busy = Mutex()
    private var pairByItself = true

    /** Does nothing if a check or a pairing is already under way. */
    suspend fun check() {
        if (!busy.tryLock()) return
        try {
            run(TvStatus.Checking, afterPairing = false) { verifyFollowingTheTv() }
            val notPaired = (mutableStatus.value as? TvStatus.Problem)?.reason == DeviceFailure.NotPaired
            if (notPaired && pairByItself) pairAndVerify()
            if (mutableStatus.value == TvStatus.Ready) locator.remember()
        } finally {
            busy.unlock()
        }
    }

    /** Shows the TV's approval prompt, then confirms the new pairing works. */
    suspend fun pair() = busy.withLock { pairAndVerify() }

    private suspend fun verifyFollowingTheTv() {
        try {
            tv.verify()
        } catch (e: DeviceException) {
            // Whatever answers (or does not) at the old address may not be our TV any more.
            if (!locator.relocate()) throw e
            tv.verify()
        }
    }

    private suspend fun pairAndVerify() {
        pairByItself = false
        run(TvStatus.Pairing, afterPairing = true) {
            setup.pair { mutableStatus.value = TvStatus.AwaitingApproval }
            tv.verify()
        }
    }

    private suspend fun run(during: TvStatus, afterPairing: Boolean, block: suspend () -> Unit) {
        mutableStatus.value = during
        try {
            block()
            mutableStatus.value = TvStatus.Ready
            pairByItself = true
        } catch (e: DeviceException) {
            mutableStatus.value = TvStatus.Problem(e.reason, afterPairing)
        } finally {
            // Cancelled part way: do not leave the screen waiting for an answer that will never come.
            if (mutableStatus.value.isBusy) mutableStatus.value = TvStatus.Unchecked
        }
    }
}
