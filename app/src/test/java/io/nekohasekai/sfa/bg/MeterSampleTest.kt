// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Test

class MeterSampleTest {
    private val id = "44faf765-4e67-4549-9e1a-507571bfc032"
    private val sample = MeterSample(100_000L, true, 9, 10, 4_294_967_297L, 256, 7, 8, 65536)

    @Test
    fun reportsCoreTotalsAndElapsedTimeWithoutIntegratingRates() {
        assertEquals("v1 tun $id 100 1 ok 9 10 4294967297 256 7 8 65536\n",
            MeterSample.frame("tun", id, 4000, 104000, true, sample))
        assertEquals("v1 proxy local 0 1 off 9 10 4294967297 256 7 8 65536\n",
            MeterSample.frame("proxy", "local", 100000, 100001, true, sample.copy(available = false)))
    }

    @Test
    fun neverReplaysOldCountersOrClaimsZeroTraffic() {
        for (value in listOf(null, sample, sample.copy(at = 105000), sample.copy(at = 104001, received = -1))) {
            assertEquals("v1 vpn local 4 1 pending\n",
                MeterSample.frame("vpn", "local", 100000, 104001, true, value))
        }
        assertEquals("v1 vpn local 0 0 pending\n",
            MeterSample.frame("vpn", "local", 1000, 999, false, null))
    }
}
