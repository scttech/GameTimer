package com.scttech.android.kotlin.gametimer.domain.session

import kotlin.time.Duration

sealed class GameTimeException(message: String) : Exception(message)

class UnknownChildException(val childId: Long) : GameTimeException("No child with id $childId")

class SessionAlreadyActiveException : GameTimeException("A session is already running")

class NoActiveSessionException : GameTimeException("There is no session to act on")

class InsufficientBalanceException(val available: Duration, val requested: Duration?) :
    GameTimeException("Requested $requested but only $available is banked")
