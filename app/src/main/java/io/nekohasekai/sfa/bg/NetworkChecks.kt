// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal interface NetworkProbes {
    suspend fun idleLatency(outbound: String): Int?
    suspend fun stun(outbound: String): StunReading?
}

internal enum class LatencyBand { Good, Fair, Poor }

internal fun latencyBand(ms: Int): LatencyBand = when {
    ms <= 100 -> LatencyBand.Good
    ms <= 250 -> LatencyBand.Fair
    else -> LatencyBand.Poor
}

internal data class StunReading(
    val address: String,
    val latencyMs: Int,
    val mapping: Int,
    val filtering: Int,
    val natSupported: Boolean,
) {
    // sing-box returns an AddrPort. Keep the complete value for the detail view.
    val host: String get() = when {
        address.startsWith("[") -> address.substringAfter('[').substringBefore(']')
        address.count { it == ':' } == 1 -> address.substringBefore(':')
        else -> address
    }
}

internal sealed interface Reading<out T> {
    data object Idle : Reading<Nothing>
    data object Running : Reading<Nothing>
    data object Failed : Reading<Nothing>
    data object TimedOut : Reading<Nothing>
    data class Ready<T>(val value: T) : Reading<T>
}

internal val <T> Reading<T>.valueOrNull: T? get() = if (this is Reading.Ready) value else null

internal data class NetworkCheckState(
    val outbound: String = "",
    val dueAt: Long? = null,
    val quality: Reading<Int> = Reading.Idle,
    val stun: Reading<StunReading> = Reading.Idle,
) {
    val running get() = quality == Reading.Running || stun == Reading.Running
}

// All events and state writes are serialized on Main. A session belongs to the
// running service, so Activity recreation and UI command reconnects do not rearm it.
internal class NetworkChecks(private val scope: CoroutineScope, private val now: () -> Long) {
    private val current = MutableStateFlow<NetworkCheckState?>(null)
    val state = current.asStateFlow()
    private var owner: Any? = null
    var session: NetworkProbes? = null
        private set
    private var automatic = true
    private var work: Job? = null
    private var selectedGroup: String? = null
    private var selections = emptyMap<String, String>()

    fun connected(owner: Any, probes: NetworkProbes, automatic: Boolean) {
        if (owner === this.owner) return
        this.owner = owner
        this.session = probes
        this.automatic = automatic
        selections = emptyMap()
        selectedGroup = null
        schedule("", 20_000)
    }

    fun disconnected(owner: Any) {
        if (owner !== this.owner) return
        work?.cancel()
        work = null
        this.owner = null
        session = null
        selectedGroup = null
        selections = emptyMap()
        current.value = null
    }

    fun setAutomatic(enabled: Boolean) {
        if (enabled == automatic) return
        automatic = enabled
        val state = current.value ?: return
        schedule(state.outbound, 0)
    }

    // Command success is authoritative even if the group stream is not live.
    fun selected(source: NetworkProbes, group: String, item: String) {
        if (source !== session || item.isEmpty()) return
        if (selectedGroup == group && selections[group] == item && current.value?.outbound == item) return
        selectedGroup = group
        selections = selections + (group to item)
        schedule(item, 450)
    }

    // Watch changes along the selected chain (e.g. a nested URLTest). Changes
    // to delays, ordering or expansion are not node switches.
    fun groupsChanged(groups: Map<String, String>) {
        if (session == null || groups.isEmpty()) return
        val previous = selections
        selections = groups
        val group = selectedGroup
        if (group == null) {
            // Until the user picks a specific group, let the core resolve its
            // default outbound. The first snapshot only establishes a baseline.
            if (current.value?.dueAt == null && groups.any { (tag, next) ->
                    next.isNotBlank() && !previous[tag].isNullOrBlank() && previous[tag] != next
                }
            ) {
                schedule("", 450)
            }
            return
        }
        val item = groups[group]?.takeIf { it.isNotBlank() } ?: return
        val seen = mutableSetOf<String>()
        var tag: String = group
        while (seen.add(tag)) {
            val next = groups[tag] ?: break
            if (!previous[tag].isNullOrBlank() && previous[tag] != next && next.isNotBlank()) {
                schedule(item, 450)
                return
            }
            tag = next
        }
    }

    fun refresh() {
        val state = current.value ?: return
        if (!state.running) schedule(state.outbound, 0, manual = true)
    }

    private fun schedule(outbound: String, waitMs: Long, manual: Boolean = false) {
        val probes = session ?: return
        work?.cancel()
        val idle = NetworkCheckState(outbound)
        if (!automatic && !manual) {
            current.value = idle
            return
        }
        current.value = idle.copy(dueAt = now() + waitMs)
        work = scope.launch {
            delay(waitMs)
            current.value = idle.copy(quality = Reading.Running, stun = Reading.Running)
            launch {
                val result = measure { probes.idleLatency(outbound) }
                ensureActive()
                current.value = current.value?.copy(quality = result)
            }
            launch {
                val result = measure { probes.stun(outbound) }
                ensureActive()
                current.value = current.value?.copy(stun = result)
            }
        }
    }

    private suspend fun <T : Any> measure(test: suspend () -> T?): Reading<T> = try {
        withTimeoutOrNull(15_000) {
            test()?.let { Reading.Ready(it) } ?: Reading.Failed
        } ?: Reading.TimedOut
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Reading.Failed
    } catch (_: LinkageError) {
        Reading.Failed
    }
}
