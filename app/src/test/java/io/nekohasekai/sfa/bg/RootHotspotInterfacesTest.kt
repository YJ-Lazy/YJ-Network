// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RootHotspotInterfacesTest {
    @Test
    fun exactNamesUseByteLimitAndPreserveOrder() {
        assertEquals(emptyList<String>(), parseRootHotspotInterfaces(" , "))
        assertEquals(listOf("ap0", "wlan@1", "热点网卡甲"),
            parseRootHotspotInterfaces("ap0, wlan@1\tap0 热点网卡甲"))
        assertNull(parseRootHotspotInterfaces("热点网卡甲1"))
        val limit = (1..64).joinToString(",") { "ap$it" }
        assertEquals(64, parseRootHotspotInterfaces("$limit,ap1")?.size)
        assertNull(parseRootHotspotInterfaces("$limit,ap65"))
    }

    @Test
    fun invalidEntryRejectsTheWholeList() {
        for (name in listOf("lo", ".", "..", "ap+", "ap*", "a/b", "a\\b", "a\"b", "a'b", "a\u0000", "a\u007f")) {
            assertNull(name, parseRootHotspotInterfaces("wlan1,$name"))
        }
    }
}
