// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

internal data class MeterSample(
    val at: Long, val available: Boolean, val up: Long, val down: Long,
    val sent: Long, val received: Long, val inbound: Long, val outbound: Long, val memory: Long,
) {
    fun fresh(now: Long) = now - at in 0L..4_000L

    companion object {
        // elapsedRealtime is monotonic, including sleep. Totals come from
        // the current core, never from integrating rate samples.
        fun frame(mode: String, id: String, start: Long, now: Long, awake: Boolean, sample: MeterSample?): String {
            val header = "v1 $mode $id " + ((now - start).coerceAtLeast(0L) / 1000) +
                if (awake) " 1 " else " 0 "
            if (sample == null || !sample.fresh(now)) return header + "pending\n"
            val values = listOf(sample.up, sample.down, sample.sent, sample.received,
                sample.inbound, sample.outbound, sample.memory)
            if (values.any { it < 0 }) return header + "pending\n"
            return header + (if (sample.available) "ok " else "off ") + values.joinToString(" ") + "\n"
        }
    }
}
