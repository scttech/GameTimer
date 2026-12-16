package com.scttech.android.kotlin.gametimer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.scttech.android.kotlin.gametimer.ui.history.HistoryRoute
import com.scttech.android.kotlin.gametimer.ui.home.HomeRoute
import com.scttech.android.kotlin.gametimer.ui.settings.SettingsRoute
import com.scttech.android.kotlin.gametimer.ui.theme.GameTimerTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GameTimerTheme {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                var historyOf by rememberSaveable { mutableStateOf<Long?>(null) }
                val history = historyOf
                when {
                    showSettings -> {
                        BackHandler { showSettings = false }
                        SettingsRoute(onBack = { showSettings = false })
                    }
                    history != null -> {
                        BackHandler { historyOf = null }
                        HistoryRoute(childId = history, onBack = { historyOf = null })
                    }
                    else -> HomeRoute(onOpenSettings = { showSettings = true }, onOpenHistory = { historyOf = it })
                }
            }
        }
    }
}
