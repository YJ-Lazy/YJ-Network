// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.app.KeyguardManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.annotation.RequiresApi
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.QuickTileState.Phase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@RequiresApi(24)
class TileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listener: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listener?.cancel()
        // Render synchronously from the current process state before collecting
        // updates. Some OEM SystemUI implementations briefly reuse a stale tile
        // instance when the notification shade is reopened.
        quickTileState.reconcileRuntime()
        render(quickTileState.state.value.phase)
        listener = scope.launch {
            quickTileState.state.collect { render(it.phase) }
        }
    }

    override fun onStopListening() {
        listener?.cancel()
        listener = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render(phase: Phase) {
        val tile = qsTile ?: return
        tile.state = when (phase) {
            Phase.Running, Phase.Standby -> Tile.STATE_ACTIVE
            Phase.Off -> Tile.STATE_INACTIVE
            Phase.Starting, Phase.Stopping -> Tile.STATE_UNAVAILABLE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(when (phase) {
                Phase.Off -> R.string.status_default
                Phase.Starting -> R.string.status_starting
                Phase.Running -> R.string.status_started
                Phase.Standby -> R.string.yj_schedule_standby
                Phase.Stopping -> R.string.status_stopping
            })
        }
        tile.updateTile()
    }

    override fun onClick() {
        quickTileState.reconcileRuntime()
        val expected = quickTileState.state.value
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) {
            unlockAndRun { toggle(expected) }
        } else {
            toggle(expected)
        }
    }

    companion object {
        // Closing the shade can destroy the tile before the start intent is sent.
        // Keep only the bounded command alive, not the tile or its listener.
        private val commands = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private fun toggle(expected: QuickTileState.Snapshot) {
            val request = quickTileState.begin(expected) ?: return
            commands.launch {
                try {
                    withTimeoutOrNull(8_000L) {
                        if (expected.phase == Phase.Off) {
                            BoxService.startIf { quickTileState.state.value == request }
                        } else {
                            BoxService.stop()
                        }
                        // Wait only for acknowledgement, never time out real startup.
                        quickTileState.state.first { it != request }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("QuickTile", "Service command failed", e)
                } finally {
                    quickTileState.rollback(request)
                }
            }
        }
    }
}
