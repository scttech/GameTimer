package com.scttech.android.kotlin.gametimer.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.scttech.android.kotlin.gametimer.ui.history.HistoryRoute
import com.scttech.android.kotlin.gametimer.ui.home.HomeRoute
import com.scttech.android.kotlin.gametimer.ui.settings.SettingsRoute
import kotlinx.serialization.Serializable

@Serializable
internal data object Home : NavKey

@Serializable
internal data object Settings : NavKey

@Serializable
internal data class History(val childId: Long) : NavKey

/** The app's screens. Each one on the back stack has its own ViewModels, cleared when it is popped. */
@Composable
fun AppNavigation() {
    val backStack = rememberNavBackStack(Home)
    // A second tap while a screen is still animating must neither stack a copy nor pop Home.
    fun open(screen: NavKey) {
        if (backStack.last() == Home) backStack.add(screen)
    }
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    NavDisplay(
        backStack = backStack,
        onBack = ::back,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<Home> {
                HomeRoute(onOpenSettings = { open(Settings) }, onOpenHistory = { open(History(it)) })
            }
            entry<Settings> { SettingsRoute(onBack = ::back) }
            entry<History> { HistoryRoute(childId = it.childId, onBack = ::back) }
        },
    )
}
