package com.scttech.android.kotlin.gametimer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.scttech.android.kotlin.gametimer.ui.AppNavigation
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GameTimerTheme { AppNavigation() }
        }
    }
}
