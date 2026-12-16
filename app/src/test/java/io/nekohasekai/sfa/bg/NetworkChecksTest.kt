// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkChecksTest {
    private val owner = Any()

    private class Probes : NetworkProbes {
        val qualityCalls = mutableListOf<String>()
        val stunCalls = mutableListOf<String>()
        var latency: suspend (String) -> Int? = { 45 }
        var binding: suspend (String) -> StunReading? = { StunReading("192.0.2.1:4321", 20, 0, 0, false) }

        override suspend fun idleLatency(outbound: String): Int? {
            qualityCalls += outbound
            return latency(outbound)
        }

        override suspend fun stun(outbound: String): StunReading? {
            stunCalls += outbound
            return binding(outbound)
        }
    }

    @Test
    fun startsOnceAtTwentySecondsEvenWithRepeatedStatusAndGroupUpdates() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        checks.connected(owner, probes, true)
        advanceTimeBy(10_000)
        checks.connected(owner, probes, true)
        checks.groupsChanged(mapOf("group" to "A"))
        advanceTimeBy(10_000)
        assertTrue(probes.qualityCalls.isEmpty())
        assertTrue(probes.stunCalls.isEmpty())
        runCurrent()
        assertEquals(45, checks.state.value?.quality?.valueOrNull)
        assertEquals("192.0.2.1", checks.state.value?.stun?.valueOrNull?.host)
        checks.groupsChanged(mapOf("group" to "A"))
        advanceTimeBy(120_000)
        assertEquals(listOf(""), probes.qualityCalls)
        assertEquals(listOf(""), probes.stunCalls)
    }

    @Test
    fun earlySwitchReplacesInitialTimerAndRapidChangesAreCoalesced() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        checks.connected(owner, probes, true)
        advanceTimeBy(5_000)
        checks.selected(probes, "group", "A")
        advanceTimeBy(200)
        checks.selected(probes, "group", "B")
        advanceTimeBy(450)
        runCurrent()
        checks.selected(probes, "group", "B")
        checks.groupsChanged(mapOf("group" to "B"))
        advanceUntilIdle()
        assertEquals(listOf("B"), probes.qualityCalls)
        assertEquals(listOf("B"), probes.stunCalls)
        assertEquals("B", checks.state.value?.outbound)
    }

    @Test
    fun followsCoreChangesOnTheDefaultRouteWithoutGuessingTheSelectedGroup() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        checks.connected(owner, probes, true)
        checks.groupsChanged(mapOf("auto" to "A"))
        checks.groupsChanged(mapOf("auto" to "B"))
        advanceUntilIdle()
        assertEquals(listOf(""), probes.qualityCalls)
        checks.groupsChanged(mapOf("auto" to "C"))
        checks.groupsChanged(mapOf("auto" to "C"))
        advanceUntilIdle()
        assertEquals(listOf("", ""), probes.qualityCalls)
        assertEquals(listOf("", ""), probes.stunCalls)
    }

    @Test
    fun followsNestedChangesButIgnoresUnrelatedGroups() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        checks.connected(owner, probes, true)
        checks.groupsChanged(mapOf("auto" to "A", "other" to "C"))
        checks.selected(probes, "group", "auto")
        advanceUntilIdle()
        checks.groupsChanged(mapOf("group" to "auto", "auto" to "A", "other" to "D"))
        advanceUntilIdle()
        assertEquals(1, probes.stunCalls.size)
        checks.groupsChanged(mapOf("group" to "auto", "auto" to "B"))
        advanceUntilIdle()
        assertEquals(listOf("auto", "auto"), probes.stunCalls)
    }

    @Test
    fun restartAndStandbyDropOldSelectionsAndTimers() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val old = Probes()
        checks.connected(owner, old, true)
        advanceTimeBy(19_000)
        checks.disconnected(owner)
        assertNull(checks.state.value)
        val next = Probes()
        checks.connected(Any(), next, true)
        checks.disconnected(owner)
        checks.selected(old, "group", "old")
        advanceUntilIdle()
        assertTrue(old.qualityCalls.isEmpty())
        assertTrue(old.stunCalls.isEmpty())
        assertEquals(listOf(""), next.qualityCalls)
        assertEquals(listOf(""), next.stunCalls)
    }

    @Test
    fun oldCallbacksCannotOverwriteANewerResultOrAStoppedSession() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        probes.latency = { node ->
            if (node == "B") 25 else withContext(NonCancellable) { delay(3_000); 900 }
        }
        checks.connected(owner, probes, true)
        checks.refresh()
        runCurrent()
        checks.selected(probes, "group", "B")
        assertNull(checks.state.value?.stun?.valueOrNull)
        advanceUntilIdle()
        assertEquals(25, checks.state.value?.quality?.valueOrNull)
        checks.selected(probes, "group", "C")
        advanceTimeBy(500)
        checks.disconnected(owner)
        advanceUntilIdle()
        assertNull(checks.state.value)
    }

    @Test
    fun absenceOfUdpDoesNotDiscardLatencyAndQualityFailureDoesNotDiscardStun() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        probes.binding = { awaitCancellation() }
        checks.connected(owner, probes, true)
        checks.refresh()
        runCurrent()
        assertEquals(45, checks.state.value?.quality?.valueOrNull)
        advanceUntilIdle()
        assertEquals(Reading.TimedOut, checks.state.value?.stun)
        assertFalse(checks.state.value!!.running)
        probes.binding = { StunReading("[2001:db8::c]:555", 8, 2, 1, true) }
        probes.latency = { error("probe failed") }
        checks.refresh()
        advanceUntilIdle()
        assertEquals(Reading.Failed, checks.state.value?.quality)
        assertEquals("2001:db8::c", checks.state.value?.stun?.valueOrNull?.host)
    }

    @Test
    fun automaticOptOutStillAllowsManualRefreshOnTheSelectedNode() = runTest {
        val checks = NetworkChecks(this) { currentTime }
        val probes = Probes()
        checks.connected(owner, probes, true)
        checks.setAutomatic(false)
        checks.selected(probes, "group", "A")
        advanceUntilIdle()
        assertTrue(probes.qualityCalls.isEmpty())
        checks.refresh()
        advanceUntilIdle()
        assertEquals(listOf("A"), probes.qualityCalls)
        assertEquals(listOf("A"), probes.stunCalls)
    }

    @Test
    fun qualityThresholdsAndAddressFormatting() {
        assertEquals(LatencyBand.Good, latencyBand(100))
        assertEquals(LatencyBand.Fair, latencyBand(101))
        assertEquals(LatencyBand.Fair, latencyBand(250))
        assertEquals(LatencyBand.Poor, latencyBand(251))
        assertEquals("2001:db8::2", StunReading("2001:db8::2", 1, 0, 0, false).host)
    }
}
