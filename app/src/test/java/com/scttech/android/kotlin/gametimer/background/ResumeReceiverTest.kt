package com.scttech.android.kotlin.gametimer.background

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ResumeReceiverTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The launcher is injected by Hilt and is not set here: reaching it would crash, so these prove it is not reached. */
    @Test
    fun `an intent with no action is ignored`() {
        ResumeReceiver().onReceive(context, Intent())
    }

    @Test
    fun `a spoofed action is ignored`() {
        ResumeReceiver().onReceive(context, Intent("com.example.EVIL"))
    }
}
