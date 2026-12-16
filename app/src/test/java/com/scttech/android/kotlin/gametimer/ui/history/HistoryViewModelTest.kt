package com.scttech.android.kotlin.gametimer.ui.history

import com.scttech.android.kotlin.gametimer.TestWorld
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val world = TestWorld()

    init {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `entries come newest first with the child's name`() = runTest(dispatcher) {
        val child = world.manager.addChild("Sam", startingBalance = 10.minutes)
        world.clock.advanceBy(1.hours)
        world.manager.adjust(child.id, 5.minutes, "Chores", BankPool.Bonus)
        val vm = HistoryViewModel(world.manager)
        vm.load(child.id)
        runCurrent()
        val state = vm.state.value
        assertTrue(state.loaded)
        assertEquals("Sam", state.childName)
        assertEquals(LedgerType.Bonus, state.entries.first().type)
        assertEquals(LedgerType.StartingBalance, state.entries.last().type)
        assertEquals(state.entries.sortedByDescending { it.at }, state.entries)
    }

    @Test
    fun `a profile that no longer exists shows no entries and no name`() = runTest(dispatcher) {
        val vm = HistoryViewModel(world.manager)
        vm.load(999)
        runCurrent()
        assertTrue(vm.state.value.loaded)
        assertEquals(null, vm.state.value.childName)
        assertFalse(vm.state.value.entries.isNotEmpty())
    }
}
