// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.bg.QuickTileState.Phase
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QuickTileStateTest {
    private val tile = QuickTileState()
    private val root = Any()
    private val local = Any()
    private val current get() = tile.state.value

    @Test
    fun openingShadeReplaysCurrentStateWithoutBinding() = runTest {
        tile.publish(root, Status.Starting)
        assertEquals(Phase.Starting, tile.state.first().phase)
        tile.publish(root, Status.Started, "running")
        assertEquals(Phase.Running, tile.state.first().phase)
        tile.publish(local, Status.Stopped)
        assertEquals(Phase.Running, tile.state.first().phase)
        tile.publish(root, Status.Stopping)
        assertNull(tile.begin(current))
        tile.publish(root, Status.Stopped)
        assertEquals(Phase.Off, tile.state.first().phase)
    }

    @Test
    fun standbySupervisorCanBeStoppedAndResumed() {
        tile.publish(root, Status.Starting)
        for (phase in listOf("stopped", "paused")) {
            tile.publish(root, Status.Started, phase)
            assertEquals(Phase.Standby, current.phase)
            val stop = checkNotNull(tile.begin(current))
            assertEquals(Phase.Stopping, stop.phase)
            tile.rollback(stop)
            assertEquals(Phase.Standby, current.phase)
            tile.publish(root, Status.Started, "running")
            assertEquals(Phase.Running, current.phase)
        }
    }

    @Test
    fun failedCommandUnlocksButLateTimeoutCannotUndoStartup() {
        val first = checkNotNull(tile.begin(current))
        assertNull(tile.begin(current))
        tile.rollback(first)
        assertEquals(Phase.Off, current.phase)
        val second = checkNotNull(tile.begin(current))
        tile.publish(root, Status.Starting)
        tile.rollback(second)
        assertEquals(Phase.Starting, current.phase)
        assertNull(tile.begin(current))
        tile.publish(root, Status.Stopped)
        assertNotNull(tile.begin(current))
    }

    @Test
    fun delayedUnlockCannotToggleReplacementService() {
        tile.publish(root, Status.Starting)
        tile.publish(root, Status.Started, "running")
        val locked = current
        tile.publish(root, Status.Stopped)
        tile.publish(local, Status.Starting)
        tile.publish(local, Status.Started)
        tile.publish(root, Status.Stopped)
        assertEquals(Phase.Running, current.phase)
        assertNull(tile.begin(locked))
        assertEquals(Phase.Stopping, tile.begin(current)?.phase)
        tile.publish(local, Status.Started)
        assertEquals(Phase.Stopping, current.phase)
        tile.publish(local, Status.Stopped)
        assertEquals(Phase.Off, current.phase)
    }
}
