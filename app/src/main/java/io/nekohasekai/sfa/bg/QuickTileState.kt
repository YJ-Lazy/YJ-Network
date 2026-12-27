// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The tile, Root controller and VPN/proxy services all live in the app process.
 * Publish on the main thread. A bound but idle service must never reset a
 * running service's tile. Only tokens are retained, never Service instances.
 */
internal class QuickTileState {
    enum class Phase { Off, Starting, Running, Standby, Stopping }
    data class Snapshot(val phase: Phase, val revision: Long)

    private val current = MutableStateFlow(Snapshot(Phase.Off, 0))
    val state = current.asStateFlow()
    private var owner: Any? = null
    private var pending: Snapshot? = null

    private fun show(phase: Phase) {
        current.value = Snapshot(phase, current.value.revision + 1)
    }

    fun publish(source: Any, status: Status, rootPhase: String = "") {
        // The API-ready signal and the later service-ready signal can describe
        // the same session. Neither should reopen a pending stop action.
        if (owner === source && status == Status.Started && current.value.phase == Phase.Stopping &&
            pending != null) return
        if (status == Status.Stopped) {
            if (owner !== source) return
            owner = null
        } else {
            if (owner !== source && status != Status.Starting) return
            owner = source
        }
        pending = null
        val phase = when (status) {
            Status.Stopped -> Phase.Off
            Status.Starting -> Phase.Starting
            Status.Stopping -> Phase.Stopping
            Status.Started -> when (rootPhase) {
                "stopped", "paused" -> Phase.Standby
                else -> Phase.Running
            }
        }
        if (phase != current.value.phase || status != Status.Started) show(phase)
    }

    /** Rebuild the tile from live service owners whenever SystemUI rebinds it.
     * The tile service may be recreated while a foreground service remains alive;
     * its in-memory StateFlow then starts at Off even though Root is still active.
     */
    fun reconcileRuntime() {
        if (pending != null) return
        val phase = when {
            RootDaemonService.managing -> when (RootDaemonService.phase.value) {
                "running" -> Phase.Running
                "paused", "stopped" -> Phase.Standby
                else -> Phase.Starting
            }
            BoxService.managing -> Phase.Running
            else -> Phase.Off
        }
        if (phase != current.value.phase) {
            owner = null
            show(phase)
        }
    }

    // A click can be delayed by unlocking. Never toggle a replacement session.
    fun begin(expected: Snapshot): Snapshot? {
        if (expected != current.value || pending != null) return null
        val next = when (expected.phase) {
            Phase.Off -> Phase.Starting
            Phase.Running, Phase.Standby -> Phase.Stopping
            else -> return null
        }
        pending = expected
        show(next)
        return current.value
    }

    fun rollback(request: Snapshot) {
        val prior = pending ?: return
        if (current.value != request) return
        pending = null
        show(prior.phase)
    }
}

internal val quickTileState = QuickTileState()
